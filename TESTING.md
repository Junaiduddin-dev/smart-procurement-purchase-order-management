# Test Cases and Defect Report

**Project:** Smart Procurement and Purchase Order Management System
**Scope:** REST APIs for login, role-based access, registration and requisition approval
**Tools:** REST Assured, JUnit, Maven, H2 in-memory database, GitHub Actions
**Last result:** 15 of 15 API tests passed on 14 December 2026, locally and in GitHub Actions (commit 941ddbd)

**Run:** `./mvnw test` (Windows: `.\mvnw.cmd test`)
**Test code:** `src/test/java/com/example/demo/ProcurementApiTest.java`

## Test cases

Each test creates its own department and users (employee, manager, finance, procurement head). Email sending is mocked.

| ID | Type | Scenario | Steps | Expected result | Status |
|---|---|---|---|---|---|
| TC01 | Functional | Valid login | Employee calls GET /auth/login | 200 with the username | Pass |
| TC02 | Negative | Wrong password | GET /requisitions with a wrong password | 401 | Pass |
| TC03 | Negative | No login | GET /requisitions without credentials | 401 | Pass |
| TC04 | Access control | Employee opens purchase orders | GET /purchase-orders | 403 | Pass |
| TC05 | Access control | Employee opens user administration | GET /admin/users | 403 | Pass |
| TC06 | Functional | Three-level approval | Submit, then approve as manager, finance, procurement head | PENDING_LEVEL_2, PENDING_LEVEL_3, APPROVED | Pass |
| TC07 | Negative | Finance skips the manager | Finance approves at level 1 | 403, status unchanged | Pass |
| TC08 | Security | Approve as another user | Employee approves using the manager's user ID | 403 | Pass |
| TC09 | Security | Employee rejects | Employee calls PUT /requisitions/{id}/reject | 403 | Pass |
| TC10 | Security | Self-register as ADMIN | POST /auth/register with role ADMIN | Account is not ADMIN | Pass |
| TC11 | Negative | Resubmit an approved requisition | PUT /requisitions/{id}/submit | 409, stays APPROVED | Pass |
| TC12 | Validation | Negative quantity | POST /requisitions with quantity -5 | 400 | Pass |
| TC13 | Security | Register over an existing account | Register using the manager's user ID | Manager can still log in | Pass |
| TC14 | Access control | Submit another user's requisition | Manager submits the employee's draft | 403 | Pass |
| TC15 | Functional | Manager rejects at level 1 | Manager calls reject | 200, REJECTED | Pass |

## Defect report

The defects were found by code review with AI assistance, then fixed. The linked tests check the fixed behaviour.

| ID | Severity | Defect (before the fix) | Fix | Test | Status |
|---|---|---|---|---|---|
| D01 | Critical | Approval trusted the user ID in the URL, so an employee could approve as a manager | Approver is taken from the login | TC08 | Fixed |
| D02 | Critical | Public registration accepted the role ADMIN | Public sign-up always creates EMPLOYEE | TC10 | Fixed |
| D03 | Critical | Registration with an existing user ID could overwrite that account | User ID from the request is ignored | TC13 | Fixed |
| D04 | High | Any role with requisition access could reject | Only the current level's approver can reject | TC09, TC15 | Fixed |
| D05 | High | An approved requisition could be submitted again | Only DRAFT can be submitted | TC11 | Fixed |
| D06 | Medium | A user could submit another user's requisition | Only the requester can submit | TC14 | Fixed |
| D07 | Medium | Negative quantity was accepted | Quantity must be greater than zero | TC12 | Fixed |

## Not yet tested

- Purchase order, shipment and closure APIs
- Rejection at levels 2 and 3
- React screens
- Performance under load
