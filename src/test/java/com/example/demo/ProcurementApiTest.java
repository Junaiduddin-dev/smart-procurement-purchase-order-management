package com.example.demo;

import com.example.demo.entity.*;
import com.example.demo.repository.*;
import com.example.demo.service.EmailService;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProcurementApiTest {

    private static final String PASSWORD = "Test@123";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired DepartmentRepository departments;
    @Autowired RequisitionRepository requisitions;
    @Autowired PasswordEncoder encoder;
    @MockitoBean EmailService emailService; // no real emails during tests

    Department department;
    User employee, manager, finance, head;

    @BeforeEach
    void setUp() {
        RestAssured.port = port;
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        department = new Department();
        department.setDepartmentName("IT-" + suffix);
        department.setManagerOfDepartment("manager-" + suffix);
        department = departments.save(department);

        employee = createUser("employee-" + suffix, "EMPLOYEE");
        manager = createUser("manager-" + suffix, "MANAGER");
        finance = createUser("finance-" + suffix, "FINANCE");
        head = createUser("head-" + suffix, "PROCUREMENT_HEAD");
    }

    private User createUser(String name, String role) {
        User user = new User();
        user.setUserName(name);
        user.setEmail(name + "@example.com");
        user.setPassword(encoder.encode(PASSWORD));
        user.setRole(role);
        user.setDepartment(department);
        return users.save(user);
    }

    private RequestSpecification as(User user) {
        return given().auth().preemptive().basic(user.getUserName(), PASSWORD);
    }

    private int createRequisition() {
        return as(employee)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "user", Map.of("userId", employee.getUserId()),
                        "department", Map.of("departmentId", department.getDepartmentId()),
                        "quantity", 2,
                        "description", "Laptops"))
                .post("/requisitions")
                .then().statusCode(200).body("status", equalTo("DRAFT"))
                .extract().path("requisitionId");
    }

    private int submittedRequisition() {
        int id = createRequisition();
        as(employee).put("/requisitions/{id}/submit", id)
                .then().statusCode(200).body("status", equalTo("PENDING_LEVEL_1"));
        return id;
    }

    private RequisitionStatus statusOf(int id) {
        return requisitions.findById(id).orElseThrow().getStatus();
    }

    // ---------- Login ----------

    @Test @DisplayName("TC01 Valid login succeeds")
    void validLogin() {
        as(employee).get("/auth/login")
                .then().statusCode(200).body("username", equalTo(employee.getUserName()));
    }

    @Test @DisplayName("TC02 Wrong password is rejected")
    void wrongPassword() {
        given().auth().preemptive().basic(employee.getUserName(), "wrong")
                .get("/requisitions").then().statusCode(401);
    }

    @Test @DisplayName("TC03 Request without login is rejected")
    void noLogin() {
        given().get("/requisitions").then().statusCode(401);
    }

    // ---------- Role-based access ----------

    @Test @DisplayName("TC04 Employee cannot open purchase orders")
    void employeeBlockedFromPurchaseOrders() {
        as(employee).get("/purchase-orders").then().statusCode(403);
    }

    @Test @DisplayName("TC05 Employee cannot open user administration")
    void employeeBlockedFromAdmin() {
        as(employee).get("/admin/users").then().statusCode(403);
    }

    // ---------- Approval workflow ----------

    @Test @DisplayName("TC06 Three-level approval in order ends as APPROVED")
    void fullApproval() {
        int id = submittedRequisition();
        as(manager).put("/requisitions/{id}/approve/{u}", id, manager.getUserId())
                .then().statusCode(200).body("status", equalTo("PENDING_LEVEL_2"));
        as(finance).put("/requisitions/{id}/approve/{u}", id, finance.getUserId())
                .then().statusCode(200).body("status", equalTo("PENDING_LEVEL_3"));
        as(head).put("/requisitions/{id}/approve/{u}", id, head.getUserId())
                .then().statusCode(200).body("status", equalTo("APPROVED"));
    }

    @Test @DisplayName("TC07 Finance cannot skip manager approval")
    void outOfOrderApproval() {
        int id = submittedRequisition();
        as(finance).put("/requisitions/{id}/approve/{u}", id, finance.getUserId())
                .then().statusCode(403);
        org.junit.jupiter.api.Assertions.assertEquals(RequisitionStatus.PENDING_LEVEL_1, statusOf(id));
    }

    // ---------- Security and validation (expected behaviour) ----------

    @Test @DisplayName("TC08 Employee cannot approve by sending the manager's user id")
    void cannotImpersonateApprover() {
        int id = submittedRequisition();
        as(employee).put("/requisitions/{id}/approve/{u}", id, manager.getUserId())
                .then().statusCode(403);
    }

    @Test @DisplayName("TC09 Employee cannot reject a requisition")
    void employeeCannotReject() {
        int id = submittedRequisition();
        as(employee).put("/requisitions/{id}/reject", id).then().statusCode(403);
    }

    @Test @DisplayName("TC10 Public registration cannot create an ADMIN")
    void cannotSelfRegisterAsAdmin() {
        String name = "intruder-" + UUID.randomUUID();
        given().contentType(ContentType.JSON)
                .body(Map.of("userName", name, "password", PASSWORD, "role", "ADMIN"))
                .post("/auth/register");
        users.findByUserName(name).ifPresent(u ->
                org.junit.jupiter.api.Assertions.assertNotEquals("ADMIN", u.getRole()));
    }

    @Test @DisplayName("TC11 Approved requisition cannot be submitted again")
    void cannotResubmitApproved() {
        int id = createRequisition();
        Requisition r = requisitions.findById(id).orElseThrow();
        r.setStatus(RequisitionStatus.APPROVED);
        requisitions.save(r);
        as(employee).put("/requisitions/{id}/submit", id).then().statusCode(409);
        org.junit.jupiter.api.Assertions.assertEquals(RequisitionStatus.APPROVED, statusOf(id));
    }

    @Test @DisplayName("TC12 Negative quantity returns 400")
    void negativeQuantity() {
        as(employee).contentType(ContentType.JSON)
                .body(Map.of("quantity", -5))
                .post("/requisitions").then().statusCode(400);
    }

    @Test @DisplayName("TC13 Registration cannot overwrite an existing account")
    void cannotOverwriteAccount() {
        String name = "intruder-" + UUID.randomUUID();
        given().contentType(ContentType.JSON)
                .body(Map.of("userId", manager.getUserId(), "userName", name, "password", PASSWORD))
                .post("/auth/register").then().statusCode(200);
        as(manager).get("/auth/login").then().statusCode(200);
    }

    @Test @DisplayName("TC14 Only the requester can submit a requisition")
    void onlyOwnerCanSubmit() {
        int id = createRequisition();
        as(manager).put("/requisitions/{id}/submit", id).then().statusCode(403);
    }

    @Test @DisplayName("TC15 Department manager can reject at Level 1")
    void managerCanReject() {
        int id = submittedRequisition();
        as(manager).put("/requisitions/{id}/reject", id)
                .then().statusCode(200).body("status", equalTo("REJECTED"));
    }
}
