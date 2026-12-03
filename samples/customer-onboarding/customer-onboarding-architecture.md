# Customer Onboarding Web Application: Solution Architecture Document

| Item | Value |
|---|---|
| Organisation | Northwind Bank (fictitious) |
| Solution | Customer Onboarding Web Application (CUST-ONB) |
| Document version | 0.9 (submitted for ARB Design tollgate) |
| Date | 2026-12-03 |
| Solution Architect | A. Sample (Retail Digital) |
| Business owner | Head of Retail Account Opening |
| Lifecycle stage | Design, build starts Q1 2027, go-live Q3 2027 |
| Exposure | External (internet-facing for customers) and internal (staff back office) |

> Fictitious test artefact for the ARB AI Agent. Any resemblance to real organisations or systems is coincidental.

---

## 1. Business context

### 1.1 Problem and goal
Today a new retail customer opens a current account by visiting a branch with paper ID. The process takes 5 to 8 working days and 38% of applicants drop out. The goal is a digital journey where a customer applies online, proves their identity by uploading an ID document and a selfie, and gets an account opened the same day when automated checks pass. Cases that fail automated checks are worked by back-office staff.

### 1.2 Business capabilities impacted
- Customer acquisition and account origination
- Know Your Customer (KYC) and Anti-Money Laundering (AML) screening
- Credit and affordability assessment (for overdraft eligibility)
- Customer communication (email and SMS)

### 1.3 Scope
In scope: personal current accounts for UK residents aged 18 and over. Out of scope: business accounts, joint accounts, and non-UK residents (later phase).

### 1.4 Success measures
- 80% of applications decided automatically within 10 minutes
- Drop-out rate below 15%
- Back-office case handling time below 30 minutes per referred case

---

## 2. Users, roles and access (RBAC)

### 2.1 Actors

| Actor | Type | Channel | Description |
|---|---|---|---|
| Applicant | External person | Customer Web App (browser, mobile web) | Member of the public applying for an account |
| Onboarding Officer | Staff | Back-office Portal | Works referred applications, requests more documents, approves standard-risk cases |
| Compliance Analyst | Staff | Back-office Portal | Reviews AML/PEP/sanctions hits and high-risk cases |
| Onboarding Supervisor | Staff | Back-office Portal | Approves high-risk cases, reassigns work, views team dashboards |
| Platform Admin | Staff (IT) | Back-office Portal and AWS console | Manages users, roles, reference data and configuration |
| Auditor | Staff (Internal Audit) | Back-office Portal | Read-only access for audit sampling |

### 2.2 Authentication
- **Applicants** register with email and password in the Keycloak `customer` realm. A one-time code is sent by SMS at registration and before final submission.
- **Staff** sign in to the Back-office Portal with username and password in the Keycloak `staff` realm, which is federated to the bank's Active Directory. Multi-factor authentication for staff will be enabled in Phase 2 once the bank-wide MFA rollout reaches the Retail Operations OU.
- Services call each other inside the cluster using a shared Keycloak client `onb-svc` (client-credentials grant). All services use this one client.
- The Platform Admin also has an AWS IAM user with the `AdministratorAccess` policy for day-to-day support of the production account.

### 2.3 Role and permission matrix

Roles are Keycloak realm roles mapped from AD groups. Each service checks the role claim in the JWT.

| Permission | Applicant | Onboarding Officer | Compliance Analyst | Onboarding Supervisor | Platform Admin | Auditor |
|---|---|---|---|---|---|---|
| Create and submit own application | ✔ | | | | | |
| View own application status | ✔ | | | | | |
| Create or edit an application on behalf of a customer (branch assisted) | | ✔ | | ✔ | ✔ | |
| View application and ID documents (PII) | | ✔ | ✔ | ✔ | ✔ | ✔ |
| Approve standard-risk application | | ✔ | | ✔ | ✔ | |
| Approve high-risk application | | | | ✔ | ✔ | |
| Clear AML / PEP / sanctions hit | | | ✔ | ✔ | ✔ | |
| Reassign cases | | | | ✔ | ✔ | |
| Manage users and role assignments | | | | | ✔ | |
| Change decision rules and reference data | | | | | ✔ | |
| Export case data to CSV | | ✔ | ✔ | ✔ | ✔ | ✔ |
| View audit trail | | | | ✔ | ✔ | ✔ |

Notes:
- An Onboarding Officer can create an application on behalf of a walk-in customer in branch and can then approve it if it is standard risk, which avoids a hand-off and keeps branch waiting time short.
- Platform Admin has all permissions so that IT support can resolve any stuck case without waiting for the business.

---

## 3. Solution overview

### 3.1 Architecture style
Microservices on Amazon EKS behind a Kong API Gateway, with a React single-page app for each channel. Synchronous REST/JSON between services; asynchronous notifications through Amazon SQS.

### 3.2 Logical components

| Component | Type | Responsibility | Technology |
|---|---|---|---|
| Customer Web App | Web client | Applicant journey: registration, application form, document and selfie upload, status | React 18, hosted on S3 + CloudFront with AWS WAF |
| Back-office Portal | Web client | Staff case work queues, case view, decisions, dashboards | React 18, hosted on S3 + CloudFront |
| Keycloak | Identity provider | Customer and staff authentication, token issuance, role claims | Keycloak 24 on EKS |
| Kong API Gateway | API gateway | Single entry for both web apps, JWT validation, rate limiting, routing | Kong Gateway 3.x on EKS |
| Onboarding Orchestrator | Service | Owns the application lifecycle and workflow, calls the other services | Java 21, Spring Boot 3 |
| Customer Profile Service | Service | Stores applicant personal details and contact data | Java 21, Spring Boot 3 |
| Document Service | Service | Stores ID document and selfie images, sends them to the IDV provider | Java 21, Spring Boot 3 |
| Decision Service | Service | Runs eligibility, KYC/AML and credit rules, calls the credit bureau | Java 21, Spring Boot 3, Drools |
| Notification Service | Service | Sends email and SMS through the messaging provider | Java 21, Spring Boot 3 |
| Onboarding DB | Database | Applications, profiles, decisions, case notes, audit events | Amazon RDS for PostgreSQL 16 |
| Document Store | Object store | ID document images and selfies | Amazon S3 (SSE-S3) |
| Notification Queue | Queue | Notification events from the Orchestrator to the Notification Service | Amazon SQS (standard queue) |

### 3.3 Key flows

**F1. Apply and verify identity (happy path)**
1. Applicant registers and signs in through Keycloak, then completes the application form in the Customer Web App.
2. The web app calls `POST /applications` and `POST /applications/{id}/documents` through Kong.
3. The Document Service stores the images in S3 and sends them to **VerifyNow** (IDV provider) through Kong's outbound route.
4. The Decision Service runs KYC/AML rules and calls **CrediScore** (credit bureau) for an affordability score.
5. If all checks pass, the Orchestrator calls the **Core Banking System** to open the account and get the account number.
6. The Orchestrator puts a `ACCOUNT_OPENED` event on the SQS queue; the Notification Service sends a welcome email and SMS through **Notifly**.

**F2. Referred case**
If any check is inconclusive, the Orchestrator creates a case in the back-office queue. An Onboarding Officer or Compliance Analyst works it and records a decision. Step 5 and 6 then run as above.

---

## 4. Integration catalogue

| # | Provider | Consumer | Purpose | Pattern | Sync/Async | Frequency / volume | Data exchanged | Protocol | Via API gateway | Data classification |
|---|---|---|---|---|---|---|---|---|---|---|
| I1 | Onboarding services (Kong) | Customer Web App | Application API | Request-response | Sync | ~2,000 applications/day, peak 15 req/s | Personal details, ID images | HTTPS REST/JSON | Yes (Kong) | Confidential |
| I2 | Onboarding services (Kong) | Back-office Portal | Case work API | Request-response | Sync | ~400 cases/day | Personal details, ID images, case notes | HTTPS REST/JSON | Yes (Kong) | Confidential |
| I3 | VerifyNow IDV (SaaS) | Document Service | Document and liveness check | Request-response | Sync | ~2,000/day | ID image, selfie, name, date of birth | HTTPS REST/JSON | Yes (Kong outbound) | TBD |
| I4 | CrediScore bureau (external) | Decision Service | Credit / affordability score | Request-response | Sync | ~2,000/day | Name, date of birth, address history | HTTPS REST/JSON, API key | No (direct from service) | TBD |
| I5 | Core Banking System (on-prem) | Onboarding Orchestrator | Open account, return account number | Request-response | Sync | ~1,700/day | Customer master data, product code | HTTP REST/JSON on port 8080 over AWS Direct Connect | No (internal network) | |
| I6 | Notification Queue (SQS) | Notification Service | Notification events | Point-to-point queue | Async | ~4,000 msgs/day | Name, email, mobile, template id | AWS SDK (HTTPS) | n/a | |
| I7 | Notifly messaging (SaaS) | Notification Service | Send email and SMS | Request-response | Sync | ~4,000/day | Name, email, mobile, message body | HTTPS REST/JSON | Yes (Kong outbound) | |

Integration notes:
- **I4:** CrediScore does not support our Kong outbound mTLS profile yet, so the Decision Service calls the bureau's public endpoint directly from its pod using an API key. A NAT gateway provides the egress IP that CrediScore allow-lists.
- **I5:** The Core Banking link runs on the private Direct Connect circuit, which is trusted, so TLS is not configured on this hop. If the Core Banking call times out, the Orchestrator retries the `openAccount` call up to 3 times.
- **I6:** The Notification Service keeps retrying a message until it is sent successfully.

---

## 5. API design
- REST/JSON APIs are exposed by each service through Kong, e.g. `/applications`, `/applications/{id}/documents`, `/cases`, `/cases/{id}/decision`.
- OpenAPI specifications will be produced by the development team during build.
- Errors are returned as JSON with an HTTP status code and a message string.
- Kong applies rate limiting of 50 requests per minute per client IP on public routes.

---

## 6. Data architecture

### 6.1 Data entities

| Entity | Store | Contains | Owner | Classification |
|---|---|---|---|---|
| Application | Onboarding DB | Product, status, timestamps, channel | Retail Account Opening | Internal |
| Applicant profile | Onboarding DB | Name, date of birth, address history, email, mobile, nationality, NI number | Retail Account Opening | Confidential |
| ID document and selfie images | Document Store (S3) | Passport or driving licence image, selfie, extracted MRZ data | Retail Account Opening | TBD |
| Decision record | Onboarding DB | KYC result, AML/PEP/sanctions result, credit score, rule outcomes | Financial Crime Ops | TBD |
| Case notes | Onboarding DB | Free text from staff | Retail Account Opening | Internal |
| Audit events | Onboarding DB (`audit_event` table) | Who did what and when | Platform team | Internal |

### 6.2 Privacy, consent and residency
- The applicant accepts the Terms and Privacy Notice with a checkbox on the first page of the form.
- All production data is hosted in AWS `eu-west-2` (London).
- Nightly RDS snapshots and S3 objects are copied to AWS `us-east-1` for disaster recovery, because the bank's DR account is set up there.

### 6.3 Retention
Application data and ID document images are kept so that staff can refer back to them for future applications, complaints and investigations. Rejected and abandoned applications are kept as well, to help detect repeat fraud attempts.

### 6.4 Encryption
- RDS storage encryption is enabled with the AWS-managed key.
- S3 uses SSE-S3 default encryption.
- All traffic from browsers is HTTPS (TLS 1.2+) terminated at CloudFront and Kong.

---

## 7. Infrastructure and deployment

| Area | Design |
|---|---|
| Cloud | AWS, single account `retail-onb-prod` plus `retail-onb-nonprod` |
| Region and zones | `eu-west-2`; EKS node group across 3 AZs |
| Compute | Amazon EKS 1.30, 2 replicas per service |
| Database | Amazon RDS PostgreSQL 16, `db.r6g.large`, **single-AZ** in Phase 1 to reduce cost; Multi-AZ to be reviewed after go-live |
| Network | VPC with public subnets (ALB, NAT) and private subnets (EKS, RDS); Direct Connect to on-prem |
| Environments | dev, test, pre-prod, prod |
| Provisioning | EKS cluster and VPC are built with Terraform. RDS instance, S3 buckets and SQS queue were created through the AWS console in the pilot and will be imported into Terraform later |
| CI/CD | GitHub Actions builds containers and deploys with Helm |

### 7.1 Configuration and secrets
- Each service reads its settings from `application.yml`, held in the `onb-config` Git repository and rendered into a Kubernetes ConfigMap per environment by Helm.
- `application.yml` holds the database URL, user and password, the VerifyNow and CrediScore API keys, the Notifly token and the `onb-svc` Keycloak client secret. The `onb-config` repository is private and restricted to the delivery team.
- All five services connect to PostgreSQL as the same database user `onb_app`, which owns all schemas, to keep connection management simple.

---

## 8. Non-functional requirements

| NFR | Target |
|---|---|
| Users | ~2,000 applicants/day; 60 back-office staff |
| Peak throughput | 15 requests/s at the gateway |
| Response time | p95 < 2 s for web app API calls (excluding IDV and bureau latency) |
| Availability | 99.5% monthly for the Customer Web App and back office |
| RPO / RTO | To be agreed with the Infrastructure team |
| Scalability | Horizontal pod autoscaling on CPU |
| Supported browsers | Last two versions of Chrome, Edge, Safari, Firefox |
| Accessibility | WCAG 2.1 AA |

---

## 9. Security
- AWS WAF in front of CloudFront with the AWS managed core rule set.
- Kong validates the JWT on every request and checks the issuer and expiry.
- Input validation is performed in each service with Bean Validation annotations.
- Container images are scanned with Trivy in the pipeline; SAST with SonarQube.
- Penetration test planned before go-live.

---

## 10. Operations and observability
- Services write logs to stdout, collected by Fluent Bit into CloudWatch Logs, retained 30 days.
- For troubleshooting, request and response bodies are logged at INFO level in all environments, including production.
- CloudWatch alarms on EKS node CPU and RDS CPU.
- Support: Retail Digital team in business hours; out of hours by the central IT service desk on a best-effort basis.

---

## 11. Architecture decisions taken

| ID | Decision | Rationale |
|---|---|---|
| D1 | Use Keycloak rather than the bank's existing CIAM product | Faster to set up for a new customer realm; team has Keycloak skills |
| D2 | Use Drools for decision rules inside the Decision Service | Business analysts can change rules without code release |
| D3 | Single-AZ RDS for Phase 1 | Cost; volumes are low at launch |
| D4 | Direct call to CrediScore without the gateway | Vendor does not support our gateway outbound profile yet |

## 12. Risks, assumptions, issues and dependencies

| Type | Description | Owner |
|---|---|---|
| Risk | VerifyNow outage stops automated decisions | Retail Digital |
| Assumption | Core Banking `openAccount` API capacity is sufficient for 1,700 calls/day | Core Banking team |
| Dependency | Bank-wide staff MFA rollout (Phase 2) | IAM programme |
| Issue | OpenAPI specs not yet produced | Dev lead |

## 13. Attachments
- `customer-onboarding-diagram.svg`: solution architecture diagram with actors, roles and RBAC summary
- `customer-onboarding.calm.json`: FINOS CALM 1.0 model of the solution
