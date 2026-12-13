package com.example.demo.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.example.demo.entity.Requisition;
import com.example.demo.entity.RequisitionStatus;
import com.example.demo.entity.User;
import com.example.demo.repository.RequisitionRepository;
import com.example.demo.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class RequisitionService {

    private final RequisitionRepository repository;
    private final EmailService emailService;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;

    public RequisitionService(
            RequisitionRepository repository,
            EmailService emailService,
            UserRepository userRepository,
            AuditLogService auditLogService) {

        this.repository = repository;
        this.emailService = emailService;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
    }

    // ==========================================
    // GET ALL REQUISITIONS
    // ==========================================

    public List<Requisition> getAllRequisitions() {
        return repository.findAll();
    }

    // ==========================================
    // GET REQUISITION BY ID
    // ==========================================

    public Requisition getRequisitionById(Integer requisitionId) {

        return repository.findById(requisitionId)
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Requisition not found"
                        )
                );
    }

    // ==========================================
    // CREATE / RAISE REQUISITION
    // ==========================================

    public Requisition createRequisition(
            Requisition requisition,
            String username) {

        if (requisition.getQuantity() == null ||
                requisition.getQuantity() <= 0) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Quantity must be greater than zero");
        }

        // Always a new record, owned by the logged-in user
        requisition.setRequisitionId(null);
        requisition.setUser(currentUser(username));

        requisition.setStatus(
                RequisitionStatus.DRAFT
        );

        requisition.setCreatedDate(
                LocalDateTime.now()
        );

        requisition.setUpdatedDate(
                LocalDateTime.now()
        );

        Requisition savedRequisition =
                repository.save(requisition);

        String performedBy = "SYSTEM";

        if (savedRequisition.getUser() != null &&
                savedRequisition.getUser().getUserName() != null) {

            performedBy =
                    savedRequisition.getUser().getUserName();
        }

        auditLogService.logAction(
                "REQUISITION_CREATED",
                "REQUISITION",
                savedRequisition.getRequisitionId(),
                performedBy,
                "Requisition created with status DRAFT"
        );

        return savedRequisition;
    }

    // ==========================================
    // SUBMIT REQUISITION
    // ==========================================

    public Requisition submitRequisition(
            Integer requisitionId,
            String username) {

        Requisition requisition = getRequisitionById(requisitionId);

        if (requisition.getUser() == null ||
                !username.equals(requisition.getUser().getUserName())) {

            throw forbidden("Only the requester can submit this requisition");
        }

        if (requisition.getStatus() != RequisitionStatus.DRAFT) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Only a DRAFT requisition can be submitted");
        }

        requisition.setStatus(
                RequisitionStatus.PENDING_LEVEL_1
        );

        requisition.setUpdatedDate(
                LocalDateTime.now()
        );

        Requisition savedRequisition =
                repository.save(requisition);

        String performedBy = "SYSTEM";

        if (savedRequisition.getUser() != null &&
                savedRequisition.getUser().getUserName() != null) {

            performedBy =
                    savedRequisition.getUser().getUserName();
        }

        auditLogService.logAction(
                "REQUISITION_SUBMITTED",
                "REQUISITION",
                savedRequisition.getRequisitionId(),
                performedBy,
                "Requisition submitted for Level 1 approval"
        );

        return savedRequisition;
    }

    // ==========================================
    // APPROVE REQUISITION
    // ==========================================

    public Requisition approveRequisition(
            Integer requisitionId,
            Integer userId,
            String username) {

        Requisition requisition = getRequisitionById(requisitionId);

        User approvingUser = currentUser(username);

        if (!approvingUser.getUserId().equals(userId)) {

            throw forbidden("You can only approve as yourself");
        }

        // ==========================================
        // GET CURRENT STATUS
        // ==========================================

        RequisitionStatus currentStatus =
                requisition.getStatus();

        checkApprover(requisition, approvingUser);

        if (currentStatus == RequisitionStatus.PENDING_LEVEL_1) {
            requisition.setStatus(RequisitionStatus.PENDING_LEVEL_2);
        } else if (currentStatus == RequisitionStatus.PENDING_LEVEL_2) {
            requisition.setStatus(RequisitionStatus.PENDING_LEVEL_3);
        } else {
            requisition.setStatus(RequisitionStatus.APPROVED);
        }

        requisition.setUpdatedDate(
                LocalDateTime.now()
        );

        Requisition savedRequisition =
                repository.save(requisition);

        // ==========================================
        // AUDIT APPROVAL
        // ==========================================

        auditLogService.logAction(
                "REQUISITION_APPROVED",
                "REQUISITION",
                savedRequisition.getRequisitionId(),
                approvingUser.getUserName(),
                "Requisition moved from "
                        + currentStatus
                        + " to "
                        + savedRequisition.getStatus()
        );

        // ==========================================
        // FINAL APPROVAL EMAIL
        // ==========================================

        if (savedRequisition.getStatus() ==
                RequisitionStatus.APPROVED) {

            emailService.sendRequisitionStatusEmail(
                    savedRequisition.getUser().getEmail(),
                    savedRequisition.getRequisitionId(),
                    savedRequisition.getStatus().name()
            );
        }

        return savedRequisition;
    }

    // ==========================================
    // REJECT REQUISITION
    // ==========================================

    public Requisition rejectRequisition(
            Integer requisitionId,
            String username) {

        Requisition requisition = getRequisitionById(requisitionId);

        // Only the approver for the current level can reject
        checkApprover(requisition, currentUser(username));

        requisition.setStatus(
                RequisitionStatus.REJECTED
        );

        requisition.setUpdatedDate(
                LocalDateTime.now()
        );

        Requisition savedRequisition =
                repository.save(requisition);

        String performedBy = username;

        // ==========================================
        // AUDIT REJECTION
        // ==========================================

        auditLogService.logAction(
                "REQUISITION_REJECTED",
                "REQUISITION",
                savedRequisition.getRequisitionId(),
                performedBy,
                "Requisition rejected"
        );

        // ==========================================
        // REJECTION EMAIL
        // ==========================================

        emailService.sendRequisitionStatusEmail(
                savedRequisition.getUser().getEmail(),
                savedRequisition.getRequisitionId(),
                savedRequisition.getStatus().name()
        );

        return savedRequisition;
    }

    // ==========================================
    // HELPERS
    // ==========================================

    private User currentUser(String username) {
        return userRepository.findByUserName(username)
                .orElseThrow(() -> forbidden("User not found"));
    }

    private ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }

    // Is this user the approver for the requisition's current level?
    private void checkApprover(Requisition requisition, User user) {

        RequisitionStatus status = requisition.getStatus();

        if (status == RequisitionStatus.PENDING_LEVEL_1) {

            if (!"MANAGER".equalsIgnoreCase(user.getRole()) ||
                    requisition.getDepartment() == null ||
                    user.getDepartment() == null ||
                    !requisition.getDepartment().getDepartmentId()
                            .equals(user.getDepartment().getDepartmentId()) ||
                    !user.getUserName().equalsIgnoreCase(
                            requisition.getDepartment().getManagerOfDepartment())) {

                throw forbidden("Only the department manager can act at Level 1");
            }

        } else if (status == RequisitionStatus.PENDING_LEVEL_2) {

            if (!"FINANCE".equalsIgnoreCase(user.getRole())) {
                throw forbidden("Only FINANCE can act at Level 2");
            }

        } else if (status == RequisitionStatus.PENDING_LEVEL_3) {

            if (!"PROCUREMENT_HEAD".equalsIgnoreCase(user.getRole())) {
                throw forbidden("Only PROCUREMENT_HEAD can act at Level 3");
            }

        } else {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Requisition is not waiting for approval");
        }
    }
}
