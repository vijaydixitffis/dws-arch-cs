# ARB AI Agent: MVP1 Solution Architecture and Delivery Plan

Status: **APPROVED, in build** · Version 0.3 · 2026-12-03 (v0.2 approved; v0.3 adds later change requests, see section 0b)
Author: Claude (acting as Enterprise / Solution Architect) for FFIS-Founder
Source brief: `ArchCaseSt-VPD.pdf` (Architecture Case Study) plus the requester's prompt in `activity.md`

> Nothing will be built or pushed until this plan is approved. Code will live in `github.com/vijaydixitffis/dws-arch-cs`.

## 0. Decisions confirmed (v0.2)

| # | Topic | Decision |
|---|---|---|
| 1 | Code location | Your repo `vijaydixitffis/dws-arch-cs`, run locally on your Mac with Docker Desktop |
| 2 | LLM | **Google Gemini** via the Gemini API. Key in a local `.env` (`GEMINI_API_KEY`, git-ignored), model name configurable (`GEMINI_MODEL`, default a current Gemini Flash model). A mock provider stays for offline demos and tests |
| 3 | Auth | Seeded demo users (SA, EA, Admin) with password login and JWT |
| 4 | KB files | Your 4 MD files plus the 9 pattern MD files are loaded **as-is** (no reformatting); see section 6a |
| 5 | Rules | I author the starter YAML rules from your KB (section 6b) |
| 6 | CALM | Target CALM 1.0 JSON; test solution artefacts and a diagram to be created later on your request |
| 7 | Admin | Role exists and is seeded; **no Admin UI** in MVP1 (KB and rules maintained via files in Git) |
| 8 | Demo example | One synthetic example (Customer Onboarding Platform) in compliant, non-compliant and incomplete variants |
| 9 | Environment | macOS, Docker Desktop |
| 10 | activity.md | Your prompts verbatim, AI responses summarised |

---

## 0b. Change requests after approval (v0.3)

| Date | Change | Effect |
|---|---|---|
| 13:44 | SA can upload any number of artefacts, including none | Intake is a 9-step wizard; only the solution name is mandatory; missing mandatory facts are requested back from the SA |
| 13:56 | Reduce test coverage for MVP1 | Smoke test + end-to-end demo run; remaining tests tracked as GitHub issues |
| 14:00 | AI review issues findings, issues, actions and ADRs | Single `ai_finding` table with `result_type` (FINDING, ISSUE, ACTION, ADR) and a `detail` JSON column; EA accepts or rejects proposed ADRs |
| 14:04 | Prioritise the sample submission; run guide descoped; parallelise | Sample `samples/customer-onboarding`; README quick start only; technical design written in a parallel thread |

## 1. Purpose and scope

The ARB AI Agent demonstrates that architecture governance can run like engineering: rules live in version control, a tollgate evaluates them automatically against a submitted solution, an AI agent assists with the parts that are hard to automate, an Enterprise Architect (EA) stays the final human approver, and every step leaves traceable evidence that is packaged into a downloadable ARB dossier (PDF).

**In scope for MVP1 (built and runnable with `docker compose up`)**

| # | Capability | Brief reference |
|---|---|---|
| F1 | Users and roles: Solution Architect (SA), Enterprise Architect (EA), Admin | Prompt 2.1 |
| F2 | EA knowledge base (principles, standards, policies, patterns) in PostgreSQL tables, loaded from your MD files | Prompt 2.2, 9 |
| F3 | End-to-end review workflow: intake → automated tollgate → AI review → EA decision → evidence and dossier | Prompt 2.3, Challenge 1 |
| F4 | Ingestion of MD and PDF documents, PDF/SVG/PNG diagrams, and FINOS CALM JSON | Prompt 2.4 |
| F5 | Governance as code: version-controlled machine-readable rules | Challenge 2 |
| F6 | Automated tollgate checks with PASS / FAIL / EXCEPTION / INSUFFICIENT_INFO and escalation | Challenge 3 |
| F7 | Evidence ledger and manual review guidance | Challenge 4 |
| F8 | AI review agent (capability 1), with a second use case designed | Challenge 5 |
| F9 | SA intake web form (only intake channel in MVP1) | Prompt 2.6 |
| F10 | ARB dossier PDF, downloadable by SA and EA | Prompt 2.7 |

**Screens (deliberately only three journeys, per prompt item 10):** SA intake form, AI agent review result (shown after submission), EA review with dossier download. A login page selects the user and role.

**Designed only (documented, not built):** Jira / Teams / ServiceNow intake, RAG over the knowledge base, the second AI use case, transition paths (bonus challenge), production hardening (SSO, HA, secrets vault).

---

## 2. Architecture principles for the solution itself

1. **Deterministic first, AI second.** Anything checkable from structured data (form fields, CALM JSON) is evaluated by the rules engine, not by an LLM. AI only extracts facts from unstructured inputs and gives advisory findings.
2. **Human in the loop by design.** The AI never approves. Only an EA can move a submission to Approved, Approved with conditions, or Rejected.
3. **Everything traceable.** Each input file is hashed, each rule result names its rule version, each AI call records model, prompt version and the sources it cited.
4. **Governance as code.** Rules are YAML files in Git, reviewed by pull request, semantically versioned, and loaded into the database at startup.
5. **Vendor neutral.** Gemini is the MVP1 model but sits behind a provider interface, so another model can be swapped in; a deterministic mock provider lets the demo run with no external calls.
6. **Simple over clever.** One backend service (modular monolith), one database, one UI. No message bus, no microservices.

---

## 3. Context view (building blocks around the system)

```mermaid
flowchart LR
    SA([Solution Architect]) -->|submits solution, docs, diagrams, CALM| ARB
    EA([Enterprise Architect]) -->|reviews, decides, approves exceptions| ARB
    ADM([Admin]) -->|maintains KB, rules, config| ARB
    subgraph ARB[ARB AI Agent]
      direction TB
      UI[React Web UI]
      API[Java REST API]
      DB[(PostgreSQL)]
    end
    GIT[["Git repo: governance/rules/*.yaml<br/>kb/*.md"]] -->|loaded at startup| ARB
    ARB -->|prompt + extracted text, PDFs, images| LLM[["Google Gemini API<br/>behind a provider port, mock for offline"]]
    ARB -->|ARB dossier PDF| SA
    ARB -->|ARB dossier PDF| EA
    FUT[[Future intakes: Jira, Teams bot, ServiceNow]] -.->|designed only| ARB
```

---

## 4. Container and component view

```mermaid
flowchart TB
    subgraph Browser
      UI["React SPA (Vite + TypeScript)<br/>Login · SA Intake · AI Review Result · EA Review"]
    end

    subgraph Compose["Docker Compose (local)"]
      NGINX["web: nginx<br/>serves SPA, proxies /api"]
      subgraph API["api: Spring Boot 3 (Java 21) modular monolith"]
        AUTH["Auth and RBAC<br/>Spring Security + JWT"]
        INTAKE[Intake module<br/>submission + file upload]
        INGEST["Ingestion module<br/>MD, PDF text via PDFBox, SVG text,<br/>PNG/PDF diagrams to image, CALM JSON parser"]
        FACTS[Fact model<br/>normalised solution facts + source + confidence]
        RULES[Tollgate rules engine<br/>YAML rules, deterministic evaluation]
        AGENT[AI Review Agent<br/>fact extraction + KB conformance findings]
        LLMP[LLM provider port<br/>Gemini adapter + Mock adapter]
        WF[Workflow module<br/>state machine + escalation]
        EVID[Evidence ledger<br/>append-only, hash-chained events]
        DOSS[Dossier generator<br/>HTML template to PDF]
        KB[Knowledge base module<br/>MD loader + query]
      end
      PG[("db: PostgreSQL 16<br/>Flyway migrations")]
      FS[("volume: uploaded files")]
    end

    UI --> NGINX --> AUTH
    AUTH --> INTAKE --> INGEST --> FACTS
    FACTS --> RULES
    FACTS --> AGENT
    KB --> AGENT
    KB --> RULES
    AGENT --> LLMP
    RULES --> WF
    AGENT --> WF
    WF --> EVID
    INTAKE --> EVID
    RULES --> EVID
    AGENT --> EVID
    EVID --> DOSS
    INTAKE --> FS
    API --> PG
```

| Building block | Responsibility | Key technology |
|---|---|---|
| React SPA | Three journeys, plain corporate styling (neutral greys, one accent colour, system font, tables and forms, no animations) | React 18, Vite, TypeScript, React Router, plain CSS |
| Auth & RBAC | Login, JWT, role guards on every endpoint | Spring Security |
| Intake | Create submission, validate form, store files with SHA-256 | Spring MVC, multipart |
| Ingestion | Turn each file into text, image, or structured model | Apache PDFBox, CommonMark, SVG text extraction, Jackson for CALM |
| Fact model | Single normalised set of solution facts (e.g. `data.classification`, `auth.mechanism`, `hosting.region`), each with source file, page, and confidence | Java records, JSONB |
| Rules engine | Evaluate versioned YAML rules against facts; produce PASS / FAIL / EXCEPTION / INSUFFICIENT_INFO | Small in-house evaluator (operators: exists, equals, in, not_in, matches, gte, lte, all_of, any_of) |
| AI Review Agent | (a) extract facts from unstructured docs and diagrams, (b) assess the solution against KB entries the rules cannot cover, citing KB IDs and source locations | Gemini (native PDF and image input) via provider port, JSON-schema constrained output |
| Workflow | State machine, role permissions per transition, escalation flags | Spring service + DB state |
| Evidence ledger | Append-only events; each event stores hash of payload plus previous hash | PostgreSQL table, SHA-256 |
| Dossier | Generate the ARB dossier PDF from evidence | Thymeleaf HTML + OpenHTMLtoPDF |
| Knowledge base | Parse your MD files into `kb_entry` and `kb_check_item`; serve to agent and UI | Markdown loader at startup |

---

## 5. End-to-end workflow (Challenge 1)

```mermaid
stateDiagram-v2
    [*] --> DRAFT: SA starts intake
    DRAFT --> SUBMITTED: SA submits form + files
    SUBMITTED --> AUTOMATED_REVIEW: system
    AUTOMATED_REVIEW --> AI_REVIEWED: ingestion, rules, AI agent done
    AI_REVIEWED --> INFO_REQUESTED: insufficient info on mandatory rule
    INFO_REQUESTED --> SUBMITTED: SA resubmits (new revision)
    AI_REVIEWED --> EA_REVIEW: EA picks up
    EA_REVIEW --> APPROVED
    EA_REVIEW --> APPROVED_WITH_CONDITIONS: exceptions granted with expiry/actions
    EA_REVIEW --> REJECTED
    EA_REVIEW --> INFO_REQUESTED
    APPROVED --> [*]
    APPROVED_WITH_CONDITIONS --> [*]
    REJECTED --> [*]
```

```mermaid
sequenceDiagram
    actor SA
    participant UI
    participant API
    participant Ingest as Ingestion
    participant Rules as Rules engine
    participant Agent as AI agent
    participant Ev as Evidence ledger
    actor EA
    SA->>UI: Fill intake form, attach MD/PDF/SVG/PNG/CALM
    UI->>API: POST /submissions (multipart)
    API->>Ev: INPUT_RECEIVED (file hashes, form snapshot)
    API->>Ingest: extract text, images, CALM model
    Ingest->>API: facts (deterministic, confidence 1.0)
    API->>Agent: extract more facts from docs/diagrams
    Agent->>API: facts with source + confidence
    API->>Rules: evaluate ruleset vX.Y against facts
    Rules->>Ev: RULE_RESULT per rule (rule id + version)
    API->>Agent: assess against KB entries not covered by rules
    Agent->>Ev: AI_FINDINGS (model, prompt version, citations)
    API->>UI: AI review result (shown to SA)
    SA->>UI: optional: request exception with justification
    EA->>UI: open review, see rules + AI findings + evidence
    EA->>API: decision, exception approvals, conditions
    API->>Ev: EA_DECISION
    API->>UI: dossier PDF available to SA and EA
```

How the stages connect: coded rules (Git) and the KB define *what good looks like*; intake supplies *evidence about the solution*; ingestion and the AI agent turn it into *facts*; the rules engine and agent turn facts into *results*; the EA turns results into a *decision*; the ledger and dossier make the whole chain *auditable*.

---

## 6. Architecture and Governance as Code (Challenge 2)

Rules live in `governance/rules/` in the repository, one YAML file per rule, reviewed by pull request. Each rule links back to the KB entry it enforces.

```yaml
# governance/rules/SEC-001-encryption-in-transit.yaml
id: SEC-001
version: 1.2.0
title: Encrypt all data in transit
kb_ref: STD-SEC-04            # standard in the knowledge base
scope:
  tollgates: [DESIGN]           # where it applies
  applies_when: { fact: solution.exposure, in: [internal, external] }
rationale: Protects confidentiality and integrity of data crossing network boundaries.
severity: BLOCKING              # BLOCKING | MAJOR | MINOR | ADVISORY
inputs:                         # facts required to evaluate
  - interfaces[*].protocol
check:
  all_of:
    - { fact: "interfaces[*].protocol", in: [HTTPS, TLS, MTLS, SFTP] }
on_fail:
  message: "Interface(s) use unencrypted protocols: {{failing_values}}"
  exception_allowed: true
  exception_approver: EA
  max_exception_days: 90
escalation:
  on: [FAIL]
  to: EA_LEAD                   # flagged on EA queue
owner: security-architecture
effective_from: 2026-01-01
```

- **Versioning:** semantic version per rule plus a ruleset version (Git commit SHA) stamped on every assessment run.
- **Loading:** at startup the API validates every YAML against a JSON schema and upserts into `rule` (old versions kept, never overwritten).
- **Expected outcomes:** each rule yields one of four outcomes with a message, evidence references, and the exact version evaluated.
- **Starter set for the demo:** about 10 to 12 rules spanning security, data, integration, hosting, resilience, and CALM structure (for example "every CALM node has an owner", "no direct database access across domains", "PII data requires classification and residency").

---

## 6a. Knowledge base mapping (from your files)

Your files already share a consistent structure, so the loader parses them directly:

| File | Entries | Parsed into |
|---|---|---|
| `ea-principles.md` | 70 principles (G, B, S, A, SW, D, I) | `kb_entry` type PRINCIPLE: statement, rationale, implications; each "Items to Verify" checkbox becomes a `kb_check_item`; **ARB Weight** from the appendix table |
| `integration-principles.md` | 38 principles (INT, API, FILE, MSG, SEC, GOV, OPS) | same as above, type INTEGRATION_PRINCIPLE |
| `ea-standards.md` | 40 standards (B-STD, D-STD, A-STD, T-STD) | type STANDARD: purpose-scope, the standard (each bullet a requirement), rationale, compliance-governance |
| `ea-patterns.zip` (9 files) | 149 patterns | type PATTERN: description, use cases, benefits (used to recognise and assess patterns named in a submission) |
| `architecture-review-taxonomy.md` | 8 review areas | `review_area`: drives the **intake form sections** and the dossier chapter structure |

ARB weight maps to rule and finding severity: Critical → BLOCKING, High → MAJOR, Medium → MINOR, Low → ADVISORY.

**Intake form sections (from the taxonomy):** solution metadata and lifecycle · business (what, why, who, business NFRs) · application (pattern, stack, resilience) · integration catalogue (table: provider, consumer, pattern, sync/async, frequency, data, protocol, gateway yes/no, NFRs) · NFRs (users, TPS, response time, availability target, RPO/RTO, SPOFs) · data (classification, PII, residency, retention, owner) · infrastructure (hosting, IaC, environments) · DevSecOps (CI/CD, SAST/DAST, secrets management) · attachments (MD, PDF, SVG, PNG, CALM JSON). Structured fields feed the rules engine directly; attachments feed the AI agent.

## 6b. Starter rule set (governance as code, derived from your KB)

About 15 deterministic rules for Critical and High items that can be checked from structured data; everything else is assessed by the AI agent using the "Items to Verify" checklists.

| Rule | Enforces | Check (simplified) | Severity |
|---|---|---|---|
| R-SEC-01 | S-03, SEC-02 | every integration protocol is encrypted (HTTPS, TLS, mTLS, SFTP) | BLOCKING |
| R-SEC-02 | S-04, A-STD-05, SEC-01 | authentication and authorisation mechanism declared for users and APIs | BLOCKING |
| R-SEC-03 | T-STD-07, SEC-04 | secrets managed by a vault, not config files | BLOCKING |
| R-DAT-01 | D-STD-03, SEC-05 | data classification declared for every data flow | BLOCKING |
| R-DAT-02 | B-09, B-STD-03 | if PII, then residency, consent and retention stated | BLOCKING |
| R-DAT-03 | D-STD-05, D-06 | retention period defined | MAJOR |
| R-INT-01 | INT-01 | external and cross-domain integrations go via API gateway, or waiver | BLOCKING |
| R-INT-02 | INT-03 | integration catalogue complete (all mandatory columns) | MAJOR |
| R-API-01 | API-06, A-STD-02 | OpenAPI spec referenced for every REST API provided | MAJOR |
| R-API-02 | API-02 | API versioning strategy declared | MAJOR |
| R-RES-01 | G-04, A-09 | availability target declared and at least 99.9% for customer-facing | BLOCKING |
| R-RES-02 | T-STD-09 | RPO and RTO defined | BLOCKING |
| R-RES-03 | I-09 | no single point of failure declared, or mitigation stated | MAJOR |
| R-OPS-01 | OPS-01, OPS-02, A-STD-06 | observability and health checks declared | MAJOR |
| R-ENG-01 | T-STD-03, I-07 | infrastructure as code used | MINOR |
| R-CALM-01 | G-09 | if CALM supplied: every node has an owner and every relationship a protocol | MAJOR |

## 7. Automated tollgate checks (Challenge 3)

| Outcome | Logic | What happens next |
|---|---|---|
| **PASS** | All required facts present (confidence ≥ threshold) and check true | Recorded; no action |
| **FAIL** | Facts present and check false | BLOCKING fails prevent approval unless an exception is granted; escalation flag per rule |
| **EXCEPTION** | Check false, but an approved exception exists (justification, compensating control, expiry) | Approved with conditions; expiry stored and printed in dossier |
| **INSUFFICIENT_INFO** | A required fact is missing, or only AI-sourced with confidence below threshold (default 0.7) | Mandatory rule → workflow moves to INFO_REQUESTED with a precise list of missing facts; non-mandatory → EA decides |

**Overall tollgate recommendation (advisory, computed):** any BLOCKING FAIL without exception → *Not ready*; any INSUFFICIENT_INFO on a mandatory rule → *More information needed*; only MINOR/ADVISORY issues → *Ready with conditions*; else *Ready*. The EA sees the recommendation but decides independently.

**Escalation:** BLOCKING fails and exception requests on mandatory policies are flagged to the EA lead; submissions waiting more than N days in EA_REVIEW are highlighted (N configurable by Admin).

---

## 8. Evidence and manual review (Challenge 4)

**Evidence ledger (`evidence_event`)**: append-only rows `{id, submission_id, revision, type, actor, timestamp, payload_json, payload_sha256, prev_hash}`. Event types: INPUT_RECEIVED, FACTS_EXTRACTED, RULESET_LOADED, RULE_RESULT, AI_FINDINGS, EXCEPTION_REQUESTED, EXCEPTION_DECIDED, EA_DECISION, DOSSIER_GENERATED. Hash chaining makes tampering detectable; a "verify chain" check is printed in the dossier.

**ARB dossier PDF contents:** cover and decision summary · solution metadata · input manifest with file hashes · ruleset version and rule results table · AI findings with KB citations and confidence · exceptions and conditions with expiry · EA decision and rationale · manual review checklist results · full evidence trail with chain verification.

**Where automation is not enough (manual EA checklist shown on the review screen):**
- Business fit and strategic alignment, cost and value trade-offs
- Quality of non-functional reasoning (capacity, resilience targets) beyond presence checks
- Diagram correctness where the diagram is an image (AI extraction is advisory)
- Validity of exception justifications and compensating controls
- Novel patterns not yet covered by rules or the KB (feeds back into new rules)

---

## 9. AI and architecture intelligence (Challenge 5)

**Capability 1 (built): AI Review Agent (Gemini)**
1. *Fact extraction:* reads MD/PDF text and diagram images (PDF pages rendered to PNG, PNG directly, SVG via text plus render) and returns facts in a strict JSON schema, each with source file, page, quoted snippet, and confidence.
2. *KB conformance review:* for KB principles/patterns that have no coded rule, the agent assesses the solution and returns findings `{kb_ref, assessment: ALIGNED | CONCERN | NOT_ADDRESSED, rationale, citations}`.
3. *CALM:* when CALM JSON is supplied it is parsed deterministically (nodes, relationships, interfaces, controls) and becomes high-confidence facts; the agent only fills gaps.

**Controls:**
| Concern | Approach in MVP1 |
|---|---|
| Data quality | Input validation on form; file type and size checks; facts carry confidence; low confidence becomes INSUFFICIENT_INFO, never a silent PASS |
| Lineage | Every AI finding stores model id, prompt template version, input file hashes, KB entry versions |
| Evaluation | A golden set of 3 synthetic submissions with expected rule outcomes; an `eval` command reports precision/recall of extracted facts and outcome agreement |
| Human oversight | AI output labelled "advisory"; EA can accept, override, or annotate each finding; overrides recorded as evidence |
| Monitoring | EA agree/override rate and INSUFFICIENT_INFO rate per rule shown in a simple stats endpoint |
| Safe use | Synthetic data only; uploaded content passed to the model as data inside delimiters with instructions to ignore embedded instructions; output must parse against schema or is discarded; no AI-initiated state changes; mock provider for offline demos |

**Use case 2 (designed only): Architecture Transition Path Advisor** (also answers the bonus challenge): compare current-state and target-state CALM models, compute node and relationship deltas, derive dependencies, propose intermediate states and sequenced migration steps, and flag assumptions, risks, and items needing human validation.

---

## 10. Data model (PostgreSQL)

```mermaid
erDiagram
    APP_USER ||--o{ SUBMISSION : submits
    APP_USER }o--|| ROLE : has
    SUBMISSION ||--o{ SUBMISSION_REVISION : has
    SUBMISSION_REVISION ||--o{ ARTIFACT : contains
    SUBMISSION_REVISION ||--o{ FACT : yields
    SUBMISSION_REVISION ||--o{ ASSESSMENT_RUN : assessed_by
    ASSESSMENT_RUN ||--o{ RULE_RESULT : produces
    ASSESSMENT_RUN ||--o{ AI_FINDING : produces
    RULE ||--o{ RULE_RESULT : evaluated_as
    KB_ENTRY ||--o{ RULE : enforced_by
    KB_ENTRY ||--o{ AI_FINDING : cited_by
    RULE_RESULT ||--o| EXCEPTION_REQUEST : may_have
    SUBMISSION ||--o{ DECISION : decided_by
    SUBMISSION ||--o{ EVIDENCE_EVENT : records
    SUBMISSION ||--o{ DOSSIER : produces
    SYSTEM_CONFIG {
        string key
        string value
    }
```

---

## 11. Delivery plan (after approval)

| Phase | Output | Demo-able result |
|---|---|---|
| 0. Setup | Repo skeleton, Docker Compose (db, api, web), Flyway baseline, CI build | `docker compose up` shows login page |
| 1. Foundations | Auth + roles + seeded users, KB loader for your MD files, rule YAML schema and loader | KB and rules visible via API |
| 2. Intake | SA intake form, file upload, hashing, evidence INPUT_RECEIVED | SA submits a synthetic solution |
| 3. Ingestion + rules | Text/diagram/CALM extraction, fact model, rules engine, four outcomes | Tollgate results appear |
| 4. AI agent | Provider port, mock + real adapter, fact extraction, KB conformance findings | AI review screen after submission |
| 5. EA review | Review screen, exceptions, decision, escalation flags, workflow | EA approves with conditions |
| 6. Evidence + dossier | Hash-chained ledger, PDF dossier, download for SA and EA | Download dossier |
| 7. Validation | Unit tests for rules engine, integration test for the end-to-end flow, golden-set eval, README run guide | Validation report |
| 8. Write-up | Technical design (all challenges + bonus), implemented vs designed table, limitations and path to production, activity.md complete, up to 5 slides if wanted | Panel-ready pack |

**Proposed repository layout**
```
arb-ai-agent/
  docker-compose.yml
  README.md                 # run guide
  activity.md               # prompt and response log
  docs/                     # this plan, technical design, diagrams (Mermaid + CALM)
  governance/rules/*.yaml   # governance as code
  governance/schema/rule.schema.json
  kb/*.md                   # your EA knowledge base files
  samples/                  # synthetic submissions (MD, PDF, SVG, PNG, CALM JSON) + expected results
  backend/                  # Spring Boot (Maven)
  frontend/                 # React (Vite)
```

**Implemented vs designed only (planned)**
| Built in MVP1 | Designed only |
|---|---|
| Challenges 1 to 4 end to end, Challenge 5 capability 1 | Challenge 5 use case 2, bonus transition paths |
| Web form intake | Jira, Teams, ServiceNow intake |
| KB in DB tables | RAG / vector search |
| Seeded users with JWT | Enterprise SSO (OIDC), secrets vault |
| Local Docker Compose | Kubernetes, HA, observability stack |

---

## 12. Remaining items

- **Approval of this plan** to start Phase 0.
- **Gemini API key**: needed only for the real AI run; build and tests use the mock provider until you add it to `.env`.
- **Test solution artefacts and CALM diagram**: to be created on your request later (Phase 7 uses them for validation).
