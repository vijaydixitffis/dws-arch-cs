# ARB AI Agent: Technical Design

Version 1.0 · 2026-12-03 · Branch `mvp1-build`
Companion documents: [PLAN.md](PLAN.md) (solution architecture and delivery plan), [governance/README.md](../governance/README.md) (rule format), [activity.md](../activity.md) (prompt and AI-usage log).

This document answers the Architecture Case Study: a short technical design for all five challenges plus the bonus (architecture transition paths), how they connect, the architecture, interface, security, data and AI considerations, and a clear line between what the proof of concept (PoC) implements and what is designed only.

---

## 1. Summary

The ARB AI Agent treats architecture governance as an engineering pipeline:

1. **Rules as code.** Standards and principles from the enterprise knowledge base (KB) become YAML rules in Git (`governance/rules/*.yaml`), each with an id, semantic version, KB references, severity, scope, required inputs, check logic and exception policy.
2. **Facts, not documents.** A Solution Architect (SA) submits an intake form plus artefacts (Markdown, PDF, SVG, PNG, FINOS CALM JSON). The system turns them into one normalised **fact set**, where every fact carries its source (FORM, CALM or AI), a confidence and a citation.
3. **Deterministic tollgate.** A rules engine with three-valued logic evaluates every active rule and returns PASS, FAIL, INSUFFICIENT_INFO or NOT_APPLICABLE; an approved, unexpired exception turns a FAIL into EXCEPTION.
4. **AI where rules cannot reach.** A Gemini-based review agent (with an offline mock) extracts facts from unstructured inputs and reviews the solution against KB principles. It returns four result types in one table: FINDING, ISSUE, ACTION and ADR. AI output is advisory only.
5. **Human decision.** An Enterprise Architect (EA) reviews rule results and AI results, records agree/disagree per AI result, decides exceptions, completes a manual checklist and takes the decision.
6. **Evidence.** Every step is written to an append-only, hash-chained evidence ledger and packaged into a downloadable ARB dossier PDF.

**Design principle:** deterministic first, AI second, human last. The AI never approves, never changes workflow state and never silently passes a rule.

---

## 2. How the pieces connect (Challenge 1: end-to-end workflow)

### 2.1 Pipeline

```mermaid
flowchart LR
    subgraph Git["Version control"]
      KB["kb/*.md<br/>principles, standards, patterns"]
      R["governance/rules/*.yaml<br/>rules as code"]
    end
    SA([Solution Architect]) -->|form + artefacts| IN[Intake]
    IN -->|SHA-256 per file| EV[(Evidence ledger)]
    IN --> ING[Ingestion<br/>text, SVG labels, CALM parse]
    ING --> F[Fact set<br/>FORM > CALM > AI]
    AIX[AI fact extraction] --> F
    ING --> AIX
    R --> RE[Rules engine<br/>3-valued logic]
    F --> RE
    RE --> AIR[AI conformance review<br/>FINDING / ISSUE / ACTION / ADR]
    KB --> AIR
    F --> AIR
    RE --> REC[Recommendation<br/>+ routing + escalation]
    AIR --> REC
    REC -->|mandatory info missing| SA
    REC --> EA([Enterprise Architect])
    EA -->|verdicts, exceptions, checklist, decision| EV
    RE --> EV
    AIR --> EV
    EV --> D[ARB dossier PDF]
```

### 2.2 Stages, inputs and outputs

| # | Stage | Input | Output | Evidence event |
|---|---|---|---|---|
| 1 | Author rules | KB principles and standards | Versioned YAML rules; ruleset hash at startup | `rule` and `ruleset` rows (every `id@version` kept) |
| 2 | Intake | Form JSON, files (md, txt, pdf, svg, png, jpg, json) | Submission + revision; artefacts with SHA-256 | `INPUT_RECEIVED` |
| 3 | Ingestion | Artefacts | Extracted text, SVG labels, CALM nodes and relationships | (part of `FACTS_EXTRACTED`) |
| 4 | Fact building | Form, CALM, AI extraction | Effective fact set with source, confidence, citation | `FACTS_EXTRACTED` |
| 5 | Tollgate | Fact set + active ruleset | One result per rule, with missing/failing facts and provenance | `RULES_EVALUATED` |
| 6 | AI review | Facts, rule results, documents, KB (Critical/High principles, standards, patterns) | FINDING, ISSUE, ACTION, ADR rows + summary + patterns identified | `AI_REVIEW_COMPLETED` |
| 7 | Routing | Rule results, exceptions, AI issues | Recommendation; next state; escalation flags | `TOLLGATE_COMPLETED` |
| 8 | SA response | Missing-info list, failed rules | Resubmission (new revision) or exception request | `INPUT_RECEIVED`, `EXCEPTION_REQUESTED` |
| 9 | EA review | Everything above | AI verdicts, exception decisions, checklist, decision | `AI_FINDING_REVIEWED`, `EXCEPTION_DECIDED`, `EA_DECISION` |
| 10 | Dossier | Ledger + submission data | ARB dossier PDF with chain verification | (generated on demand) |

### 2.3 Workflow states

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED
    SUBMITTED --> IN_AUTOMATED_REVIEW
    IN_AUTOMATED_REVIEW --> INFO_REQUESTED: mandatory rule INSUFFICIENT_INFO
    IN_AUTOMATED_REVIEW --> PENDING_EA_REVIEW
    IN_AUTOMATED_REVIEW --> REVIEW_FAILED: technical error
    INFO_REQUESTED --> SUBMITTED: SA resubmits (revision n+1)
    REVIEW_FAILED --> SUBMITTED: resubmit or EA re-run
    PENDING_EA_REVIEW --> SUBMITTED: SA resubmits or EA re-runs
    PENDING_EA_REVIEW --> APPROVED
    PENDING_EA_REVIEW --> APPROVED_WITH_CONDITIONS
    PENDING_EA_REVIEW --> REJECTED
```

Each resubmission creates a new revision; earlier revisions, their facts, runs and evidence are kept, so the dossier shows the full history.

**Assumptions:** one tollgate (design approval) is modelled; the SA form is the only intake channel; the review runs asynchronously in the same service. **Limitations:** no multi-tollgate lifecycle (concept, design, pre-production), no SLA timers, no notifications.

---

## 3. Architecture and Governance as Code (Challenge 2)

### 3.1 Approach

Each rule is one YAML file, reviewed by pull request, owned by an architecture domain, and traced to the KB entries it enforces. Example (as implemented):

```yaml
id: R-SEC-02
version: 1.0.0
title: Authentication and authorisation declared for users and services
kb_refs: [S-04, A-STD-05, SEC-01]
severity: BLOCKING          # from KB ARB weight Critical
mandatory: true             # INSUFFICIENT_INFO sends the submission back to the SA
rationale: Every user and service interaction must be authenticated and authorised through enterprise IAM.
inputs: [security.userAuth, security.serviceAuth, security.authorization]
check:
  all_of:
    - { fact: security.userAuth, op: not_empty }
    - { fact: security.serviceAuth, op: not_empty }
    - { fact: security.authorization, op: not_empty }
    - { fact: security.userAuth, op: not_in, value: [NONE, BASIC, ANONYMOUS] }
on_fail:
  message: "Authentication approach is not acceptable: {{failing}}"
  exception_allowed: false
escalation: { outcomes: [FAIL], to: EA_LEAD }
owner: security-architecture
```

| Element | Purpose |
|---|---|
| **Scope** | `applies_when` (e.g. R-CALM-01 only when a CALM model is supplied; R-DAT-02 only when PII is present). A false condition gives NOT_APPLICABLE. |
| **Rationale** | Plain-language reason, printed with every result and in the dossier. |
| **Inputs** | Fact keys the rule needs. A missing or low-confidence input gives INSUFFICIENT_INFO, never PASS. |
| **Check** | Condition tree: `all_of`, `any_of`, `not`, `each` (with `where`, `require`, `label`) and leaves `{fact, op, value}`; operators `not_empty`, `equals`, `is_true`, `in`, `not_in`, `gte`, `lte`, `matches`. |
| **Expected outcome** | PASS / FAIL / INSUFFICIENT_INFO / NOT_APPLICABLE, plus EXCEPTION after an approved waiver; message lists failing values. |
| **Exception policy** | `exception_allowed`, `max_exception_days` (e.g. 90). |
| **Escalation** | Outcomes that flag the submission and who it goes to. |
| **Traceability** | `id@version` and file SHA-256 on every result; ruleset hash on every run. |

**Severity mapping from the KB:** ARB weight Critical → BLOCKING, High → MAJOR, Medium → MINOR, Low → ADVISORY.

### 3.2 Starter rule set (17 rules, implemented)

| Domain | Rules | What they check |
|---|---|---|
| Security | R-SEC-01, 02, 03 | Encrypted protocols on every integration; user/service authN and authZ declared and acceptable; secrets in a vault/KMS, not config files |
| Data | R-DAT-01, 02, 03 | Classification on every flow; PII needs residency, consent and retention; retention defined |
| Integration and API | R-INT-01, 02, R-API-01, 02 | External/cross-domain integrations via API gateway; integration catalogue complete; OpenAPI referenced; versioning declared |
| Resilience | R-RES-01, 02, 03 | Availability ≥ 99.9% for customer-facing; RPO/RTO defined; SPOFs mitigated |
| Operations and engineering | R-OPS-01, R-ENG-01, 02 | Observability and health checks; infrastructure as code; shift-left security (SAST, threat model) |
| Model quality | R-CALM-01 | Every CALM node has an owner; every connection has a protocol |

Only items that can be decided from structured facts are coded. Everything that needs judgement (for example segregation of duties, idempotency, dead-letter handling) is left to the AI review and the EA.

### 3.3 Lifecycle

```mermaid
flowchart LR
    A[Propose rule change<br/>pull request] --> B[Review by rule owner + EA<br/>CI: schema + golden-set tests]
    B --> C[Merge, bump semver]
    C --> D[Startup loader validates,<br/>stores id@version immutably]
    D --> E[New ruleset hash stamped<br/>on every assessment]
```

**Assumptions:** rules are authored by architects comfortable with YAML; fact keys are a controlled vocabulary shared by the form, CALM parser and AI prompt. **Limitations:** the loader validates required fields, severity and semver but does not yet enforce a JSON Schema, and only warns when a rule file changes without a version bump; rule changes take effect on restart; no per-tollgate rule selection yet.

---

## 4. Automated tollgate checks (Challenge 3)

### 4.1 Representative data

The PoC uses a synthetic **Customer Onboarding Web Application** (SAD in Markdown, SVG diagram, CALM JSON, in [samples/customer-onboarding/](../samples/customer-onboarding/)) with 18 deliberately planted gaps and an answer key kept out of the repository so it cannot leak into a review. Facts come from three sources, merged with precedence **FORM > CALM > AI** (higher confidence wins within a source).

### 4.2 Outcome logic (three-valued)

| Outcome | Condition | Consequence |
|---|---|---|
| **PASS** | All inputs present with confidence ≥ 0.7 and the check is true | Recorded, no action |
| **FAIL** | Inputs present and the check is false (the engine reports which values failed) | BLOCKING FAIL → recommendation NOT_READY; escalated if the rule says so; SA may request an exception if allowed |
| **EXCEPTION** | A FAIL covered by an EA-approved exception that has not expired | Counts as conditional; expiry and compensating control appear in the dossier |
| **INSUFFICIENT_INFO** | A required input is missing, or only AI-sourced with confidence < 0.7, or applicability cannot be decided | Mandatory rule → state INFO_REQUESTED with a precise list of missing facts; non-mandatory → EA decides |
| **NOT_APPLICABLE** | `applies_when` is false | Recorded for completeness |

`all_of` is FALSE if any child is FALSE, else UNKNOWN if any child is UNKNOWN; `any_of` is TRUE if any child is TRUE; `each` evaluates every item and names failing items (for example `I5 (protocol=HTTP)`). A FAIL always wins over UNKNOWN, so a clear violation is never hidden by missing data elsewhere.

### 4.3 Recommendation and escalation

| Recommendation | Rule |
|---|---|
| NOT_READY | Any BLOCKING FAIL without an approved exception |
| MORE_INFO_NEEDED | Any mandatory rule INSUFFICIENT_INFO |
| READY_WITH_CONDITIONS | Any other FAIL, EXCEPTION, INSUFFICIENT_INFO, or a BLOCKING AI ISSUE / CONCERN |
| READY | Everything else |

The recommendation is advisory: the EA sees it next to their own decision, and `/api/stats` reports how often EA decisions agree with it. Rules with an `escalation` block flag the submission (`escalated`, `escalation_reason`) for the EA lead.

**Exception process:** SA requests (rule, justification, compensating control, days ≤ rule maximum) → EA approves or rejects with a note → expiry date stored → effective outcome recomputed → all three steps in the ledger. **Limitations:** escalation is a flag on the EA queue, not a notification; there is no ageing timer for submissions waiting on the EA.

---

## 5. Evidence and manual review (Challenge 4)

### 5.1 Evidence ledger

`evidence_event` is append-only (a database trigger rejects UPDATE and DELETE) and hash-chained:

```
payload_sha256 = sha256(canonical JSON payload, keys sorted)
event_hash     = sha256(prev_hash | seq | type | actor | timestamp | payload_sha256)
```

| What must be traceable | Where it is recorded |
|---|---|
| Inputs | `INPUT_RECEIVED`: form snapshot, file names, sizes, SHA-256 per file, revision |
| Rule versions | `RULES_EVALUATED`: ruleset hash; per rule `id`, `version`, file SHA-256 (in `rule_result.details`) |
| Facts and provenance | `FACTS_EXTRACTED` + `fact` table: value, source, confidence, citation |
| AI results | `AI_REVIEW_COMPLETED`: provider, model, prompt version, input file hashes, every result with type, KB ref, confidence and whether the KB ref was verified |
| Results | `TOLLGATE_COMPLETED`: recommendation, routing, missing info, escalations |
| Exceptions | `EXCEPTION_REQUESTED`, `EXCEPTION_DECIDED` (approver, note, expiry) |
| Human oversight of AI | `AI_FINDING_REVIEWED`: EA agree/disagree with a note |
| Decisions and approvals | `EA_DECISION`: outcome, rationale, conditions, manual checklist |

`GET /api/submissions/{id}/evidence` returns the events with a chain verification result; the dossier prints the verification and head hash, so anyone can recompute it.

### 5.2 ARB dossier (PDF)

Sections: 1 solution overview · 2 input manifest with hashes · 3 tollgate results with rule versions · 4 AI review (advisory) by result type · 5 exceptions · 6 EA decision and manual checklist · 7 facts and provenance · 8 hash-chained evidence trail.

### 5.3 Where automation is insufficient

The EA review screen shows this checklist; answers are stored with the decision.

| Manual check | Why automation is not enough | Evidence or expertise needed |
|---|---|---|
| Business fit and alignment to target architecture and roadmap | Strategy is not in the fact model | EA judgement; roadmap and capability map |
| Economics (3 and 5 year TCO, budget) | Cost data is not submitted or modelled | Finance input; EA judgement |
| NFR reasoning is credible, not just present | Rules check presence and thresholds, not quality | Capacity model, load test results, resilience architect |
| Diagram matches the narrative | AI reads images but can be wrong | EA comparison of diagram, SAD and CALM |
| Exception justification and compensating controls | Adequacy is a risk judgement | Security/risk owner sign-off |
| Reuse of shared platforms | Requires portfolio knowledge | EA and platform owners |
| Novel patterns or risks | Not yet covered by rules or KB | Domain expert; feeds new rules back into Git |
| AI results reviewed | AI is advisory | EA agree/disagree with a reason per result |

**Limitations:** single EA approver (no four-eyes or delegated approvals); the ledger is tamper-evident, not tamper-proof (a database administrator could rewrite the whole chain); no external anchoring or signature yet.

---

## 6. AI and architecture intelligence (Challenge 5)

### 6.1 Capability 1 (implemented): AI Review Agent

| Aspect | Design |
|---|---|
| Purpose | Cover what deterministic rules cannot: read unstructured documents and diagrams, judge design quality against KB principles, and draft follow-ups |
| Provider | Google Gemini via REST `generateContent` behind a `ReviewModel` port; PDFs and PNG/JPEG diagrams sent natively for multimodal reading; `MockReviewModel` (deterministic heuristics) for offline demos and tests. Provider selected by `AI_PROVIDER` (`auto`, `gemini`, `mock`) |
| Call 1: fact extraction | Returns facts restricted to an allow-list of keys, each with confidence, source location and a short quote. Unknown keys and empty values are dropped |
| Call 2: conformance review | Input: form, effective facts, rule results, documents, KB (Critical and High principles with their "items to verify", standards, pattern catalogue). Output: summary, patterns identified, and four result types |
| Result types | One table `ai_finding`, discriminated by `result_type`: **FINDING** (per principle: ALIGNED / CONCERN / NOT_ADDRESSED, rationale, recommendation, citations), **ISSUE** (problem or risk with severity and impact), **ACTION** (owner, priority, due in days, done-when), **ADR** (context, proposed decision, alternatives, consequences; status PROPOSED until the EA agrees) |
| Severity | FINDING severity is derived from the cited KB entry's ARB weight, not from the model. ISSUE severity is validated against the four allowed values. ACTION priority maps HIGH/MEDIUM/LOW to MAJOR/MINOR/ADVISORY |

### 6.2 Controls

| Concern | How it is handled |
|---|---|
| **Data quality** | File type allow-list and size limits; text extraction recorded per artefact; every fact has a confidence; AI facts below 0.7 cannot pass a rule (they give INSUFFICIENT_INFO); form facts outrank CALM, CALM outranks AI; the agent is told to omit rather than guess and to report contradictions in `notes` |
| **Lineage** | Each run stores provider, model, prompt version (`review-v1.0`), ruleset hash; the evidence event lists input file hashes; each result stores citations (file, location, quote) and a `kbVerified` flag (KB refs not found in the KB are stored without a ref) |
| **Evaluation** | Golden-set method: the Customer Onboarding sample has 18 planted gaps and an answer key; score rule outcomes (expected vs actual per rule) and AI recall (gaps found), precision (findings judged valid by an EA) and citation accuracy. Run on every prompt or model change and compare against the previous version |
| **Human oversight** | Every AI result is labelled advisory; the EA records AGREE/DISAGREE with a note per result; ADRs need EA agreement to count as accepted; only the EA can change the decision state |
| **Monitoring** | `/api/stats`: EA verdicts by result type (agreement rate), rule outcome distribution (e.g. rising INSUFFICIENT_INFO for a rule signals a form or extraction gap), EA decision vs agent recommendation. Runs with AI errors are marked `COMPLETED_WITH_AI_ERRORS` and still reach the EA with deterministic results |
| **Safe production use** | Synthetic data only in the PoC; uploaded content is wrapped in `<document>` delimiters and the system instruction says to treat it as untrusted data and report embedded instructions; JSON-only output, parsed and validated, invalid fields defaulted or dropped; the AI has no tools and cannot change state; API key only in `.env`; graceful degradation when the model fails |

### 6.3 Use case 2 (designed only): Architecture Transition Path Advisor

Compares current-state and target-state CALM models and proposes sequenced migration steps. It reuses the same fact model, KB, rules engine and evidence ledger. Detailed in section 7.

**Other candidate use cases** (not designed further): KB gap mining (cluster EA disagreements and novel findings to propose new rules as pull requests); portfolio drift detection (run the ruleset nightly against CALM models of live systems).

**Assumptions:** a capable multimodal model is available under an enterprise agreement that prevents training on inputs. **Limitations:** the KB is sent in the prompt (no retrieval), which caps the number of principles per call to Critical and High; no structured-output schema enforcement on the model side beyond `application/json`; the mock cannot read raster images; LLM output is not reproducible run to run, which is why rule outcomes never depend on it alone.

---

## 7. Bonus: Architecture transition paths (designed only)

### 7.1 Approach

```mermaid
flowchart LR
    C[Current-state CALM<br/>+ inventory, CMDB] --> N[Normalise both models<br/>same ids, types, owners]
    T[Target-state CALM<br/>+ standards, roadmap] --> N
    N --> G[Gap analysis<br/>node and relationship diff]
    G --> DEP[Dependency graph<br/>consumers, data flows, shared infra]
    DEP --> CON[Apply constraints<br/>freeze windows, contracts, budget,<br/>rules engine on each state]
    CON --> S[Generate intermediate states<br/>and sequencing options]
    S --> AI[AI: explain, propose<br/>patterns e.g. strangler fig]
    AI --> H[Human validation<br/>EA + domain owners]
    H --> P[Transition plan<br/>+ ADRs + evidence]
```

| Step | Method | Output |
|---|---|---|
| 1. Normalise | Map both CALM models to a common id space; flag nodes that cannot be matched | Matched pairs, unmatched list (data-quality issue) |
| 2. Gaps | Diff nodes, relationships, interfaces and controls: ADD, REMOVE, CHANGE (e.g. protocol HTTP → mTLS, direct call → gateway), UNCHANGED | Gap list, each tagged with the rule or KB entry it relates to |
| 3. Dependencies | Build a directed graph from relationships; a change to a node depends on changes to the nodes it calls and blocks its consumers; data migrations precede decommissioning | Dependency DAG; cycles reported as "needs a coexistence step" |
| 4. Constraints | Hard: ordering, regulatory deadlines, change freezes, contract end dates. Soft: team capacity, cost, risk appetite | Constraint set |
| 5. Intermediate states | Topological sort into waves; each wave is a complete CALM model; run the **same rules engine** on every intermediate state so no step makes the architecture non-compliant (or the step is flagged as needing a time-bound exception) | Sequence of compliant (or flagged) states |
| 6. Options | Generate 2 or 3 sequences (e.g. risk-first, value-first, lowest-cost) and score them on risk, effort, value delivered early, and number of exceptions needed | Comparable options with trade-offs |
| 7. Recommend | AI explains each option in plain language, proposes migration patterns from the KB (strangler fig, parallel run, anti-corruption layer) and drafts ADRs; it does not choose | Recommended path + ADR drafts |
| 8. Validate | EA and domain owners accept, reorder or reject steps; their changes are recorded | Approved transition plan in the evidence ledger |

### 7.2 Making uncertainty explicit

| Item | How it is shown |
|---|---|
| Assumptions | Each step lists assumptions (e.g. "consumer X can move to v2 API by Q2") with an owner to confirm |
| Data quality | Completeness score of each model (unmatched nodes, missing owners, missing protocols, R-CALM-01 results); low scores block automatic sequencing |
| Risks | Per step: blast radius (number of dependents), data migration, reversibility |
| Trade-offs | Option comparison table; ADRs record the rejected alternatives |
| Human validation | Steps that touch Critical KB principles, need an exception, or rely on AI-proposed facts are marked "requires sign-off" and cannot be marked approved by the system |

**Assumptions:** both states are available as CALM (or can be generated from a CMDB). **Limitations:** effort and cost estimates need human input; the quality of the result is bounded by the quality of the current-state model, which is usually the weakest input.

---

## 8. Architecture, interface, security and data considerations

### 8.1 Solution architecture

| Building block | Technology | Notes |
|---|---|---|
| Web UI | React 18, Vite, TypeScript; nginx serves the SPA and proxies `/api` | Three journeys: SA intake wizard, AI review result, EA review |
| API | Spring Boot 3, Java 21, modular monolith | Packages: `security`, `review` (intake, orchestrator, workflow, outcomes), `ingest`, `rules`, `ai`, `kb`, `evidence`, `dossier` |
| Database | PostgreSQL 16, Flyway | Tables: users, KB, rules, ruleset, submission, revision, artifact, fact, assessment_run, rule_result, ai_finding, exception_request, decision, evidence_event |
| AI | Gemini REST behind `ReviewModel` port; mock adapter | Vendor-neutral by design: a new adapter implements two methods |
| Runtime | Docker Compose (db, api, web) | Local only |

### 8.2 Interfaces (REST, JSON, JWT bearer)

| Endpoint | Role | Purpose |
|---|---|---|
| `POST /api/auth/login` | any | Login, returns JWT |
| `POST /api/submissions` (multipart) | SA | Submit form + files; starts the automated review |
| `POST /api/submissions/{id}/resubmit` | SA | New revision |
| `GET /api/submissions`, `/{id}` | SA (own), EA | List and detail: facts, rule results, AI results, exceptions, decisions |
| `POST /api/submissions/{id}/exceptions` | SA | Request an exception |
| `POST /api/submissions/{id}/exceptions/{exId}/decision` | EA | Approve or reject |
| `POST /api/submissions/{id}/findings/{fid}/verdict` | EA | Agree or disagree with an AI result |
| `POST /api/submissions/{id}/decision` | EA | Final decision with checklist |
| `POST /api/submissions/{id}/rerun` | EA | Re-run the tollgate (e.g. after a rule change) |
| `GET /api/submissions/{id}/evidence` | SA, EA | Ledger with chain verification |
| `GET /api/submissions/{id}/dossier.pdf` | SA, EA | ARB dossier |
| `GET /api/kb`, `/api/kb/{id}`, `/api/kb/review-areas`, `/api/rules` | any | KB and active rules |
| `GET /api/stats` | EA, Admin | Monitoring |

Future intake channels (Jira, Teams, ServiceNow) would call the same submission endpoint through an adapter; CI pipelines could call it with a CALM file to run the tollgate as a pipeline step.

### 8.3 Security

| Area | PoC | Production |
|---|---|---|
| Identity | Seeded users, BCrypt passwords, JWT (8 h), role checks on every endpoint; SA sees only own submissions | Enterprise OIDC SSO, MFA, groups mapped to roles |
| Secrets | `.env` (git-ignored) for Gemini key and JWT secret | Vault/KMS, rotation |
| Uploads | Type allow-list, size limits, SHA-256, stored on a volume | Malware scan, object storage with encryption and retention |
| Prompt injection | Delimited untrusted content, guardrail system instruction, output schema checks, no tools, no state changes by AI | Add input scanning, output filtering, red-team test set |
| Audit | Hash-chained, append-only ledger | WORM storage or external anchoring; signed dossiers |
| Data to the model | Synthetic data only | Enterprise model endpoint with no training on data, region pinning, DLP on outbound prompts |

### 8.4 Data

- **Fact model** is the contract between intake, CALM, AI and rules; its keys are listed once in the prompt (`Prompts.FACT_KEYS`) and in `FormFacts.AI_ALLOWED_KEYS`.
- **Classification:** submissions can contain confidential design details, so the store is treated as Confidential; uploads and evidence are retained with the submission.
- **Versioning:** KB entries carry content hashes; rules are immutable per version; revisions keep every earlier form and artefact.

---

## 9. Implemented vs designed only

| Area | Implemented in the PoC (branch `mvp1-build`) | Designed only |
|---|---|---|
| Challenge 1: workflow | Intake → ingestion → facts → rules → AI → routing → EA decision → dossier; revisions, re-run | Multiple tollgates per lifecycle; SLA timers; notifications; Jira/Teams/ServiceNow intake; CI pipeline step |
| Challenge 2: governance as code | 17 YAML rules from the KB; loader with validation, immutable `id@version`, ruleset hash; condition DSL with 8 operators and `each` | JSON Schema in CI; PR-time golden tests; per-tollgate rule sets; hot reload; rule authoring UI |
| Challenge 3: tollgate checks | Three-valued engine; PASS/FAIL/INSUFFICIENT_INFO/NOT_APPLICABLE/EXCEPTION; recommendation; escalation flags; exception request and approval with expiry | Escalation notifications and ageing; exception register across submissions; expiry reminders |
| Challenge 4: evidence and manual review | Append-only hash-chained ledger with DB trigger; chain verification; dossier PDF; manual checklist stored with the decision; AI verdicts | External anchoring/signing; four-eyes approvals; evidence export to GRC tools |
| Challenge 5: AI | Capability 1 with Gemini and mock; fact extraction; FINDING/ISSUE/ACTION/ADR in one table; guardrails; lineage; EA verdicts; stats endpoint | Use case 2 (transition advisor); RAG over the KB; automated golden-set eval harness; drift and cost dashboards |
| Bonus: transition paths | Not implemented | Full method in section 7 |
| Platform | Docker Compose, JWT, seeded users | Kubernetes, HA database, SSO, vault, observability stack |

---

## 10. Validation approach

| What | How | Status |
|---|---|---|
| Rule engine logic | Unit tests per operator and per outcome (PASS, FAIL, UNKNOWN propagation through `all_of`/`any_of`/`not`/`each`, low-confidence handling, `applies_when`) | Planned (tests were deprioritised behind the sample submission) |
| Starter rules against the sample | Submit the Customer Onboarding sample; compare each rule outcome to the answer key (G01–G18 map to rule ids) | Manual run during demo; expected recommendation NOT_READY |
| AI review quality | Score the AI results against the answer key: recall of planted gaps (target: all 8 deterministic BLOCKING items and at least 6 of the AI-only or cross-artefact gaps), precision via EA verdicts, citation accuracy (quote exists at the location) | Method defined; scored manually |
| Hardest case | G12: an undocumented PII flow present only in the CALM model; tests whether the agent cross-checks artefacts | Included in the sample |
| Evidence integrity | Call the evidence endpoint and check `valid: true`; alter a payload directly in the database (with the trigger disabled) and check that verification fails at the right `seq` | Manual |
| End to end | SA submits → AI review screen → EA agrees/disagrees, decides exception, decides → dossier downloads with all sections | Manual demo script |
| Mock vs Gemini | Run the same sample with both providers; the deterministic rule results must be identical, AI results will differ | Manual |

**Where manual review stays needed:** every AI result (EA verdict), diagram interpretation, exception adequacy, and the items in section 5.3.

---

## 11. Key limitations

1. One tollgate, one intake channel, one EA approver.
2. Rule loader warns instead of failing on a changed rule without a version bump; no JSON Schema yet.
3. AI is non-deterministic and sees only Critical and High principles (prompt size); KB references are verified but citations are not automatically checked against the source.
4. The mock provider is keyword based and cannot read images; it exists for offline demos, not for quality.
5. Ledger is tamper-evident inside one database, not tamper-proof.
6. No automated test suite or evaluation harness yet; validation is by the golden sample and manual checks.
7. Synthetic data only; no data protection controls for real confidential designs.

## 12. Steps toward production

1. **Hardening:** OIDC SSO with MFA, secrets in a vault, malware scanning, object storage, TLS everywhere, signed dossiers, ledger anchoring (e.g. periodic head hash to WORM storage).
2. **Governance as code in CI:** JSON Schema for rules, fail on changed-without-bump, golden tests per rule run on every pull request, rule owners as CODEOWNERS.
3. **Evaluation harness:** automate the golden-set scoring; grow the set with real (sanitised) reviews and EA verdicts; block prompt or model changes that reduce recall or precision.
4. **AI platform:** enterprise model endpoint with data-residency and no-training terms; strict JSON schema output; retrieval over the KB so every principle can be considered; cost and latency monitoring; fallback provider.
5. **Workflow:** multiple tollgates, four-eyes approval for BLOCKING exceptions, notifications, SLA ageing, exception register with expiry reminders.
6. **Integration:** Jira/ServiceNow intake adapters; tollgate as a CI/CD step that takes CALM from the repository; export evidence to GRC tooling.
7. **Scale and operations:** Kubernetes deployment, HA PostgreSQL, async job queue for reviews, metrics and tracing, backup and DR.
8. **Transition advisor:** build use case 2 on the same fact model and rules engine (section 7).

---

## 13. Use of AI assistants

The plan, rules, code and this document were produced with Claude acting as solution architect and developer, from the requester's prompts (logged in `activity.md`). The requester set the decisions (stack, Gemini, roles, KB files, scope). Outputs are validated by reviewing the generated code against the plan, by running the stack locally with the sample submission, and by scoring the agent's review against the sample's answer key (section 10). Rule semantics and severities were checked against the KB ARB weights.
