# Activity Log: ARB AI Agent

Log of prompts given to the AI assistant (Claude, Opus 5.5) and its responses, from the initial prompt onwards. Times are UTC.

---

## Entry 1 · 2026-12-03 13:28 · Prompt (FFIS-Founder)

> You are an experienced Enterprise and Solution architect who can develop Web applications and have 25+ years experience.  Refer the PDF shared and design and architect a simple AI solution which reviews solution architecture. Follow the instructions as below
>
> 1. Note all the prompts and AI tool response into a markdown file called activity.md including this prompt onwards
> 2. This AI solution in question is called ARB AI Agent which has features
>    1. A set of users and roles such as Solution Architect(SA) who submits solution and Enteprise Architect (EA) who reviews solution and Admin who maintains the system configs
>    2. There is a simplistic knowledgebase of EA (principles, standards, policies, patterns etc) are setup in backend Database (intended to be used as RAG but only in future MVP). Current MVP just uses DB table
>    3. There is end to end workflow setup of review cycle from submission to review and approval where EA will be the human in the loop as final approval authority
>    4. This AI agent can review solution documents in MD file, PDF file formats as well as diagrams in PDF, SVG, PNG formats. The diagrams maybe CALM specification complaint (finos CALM)
>    5. The solution implements all 1 to 5 bullet point challenges mentioned in PDF assignment in addition to features above
>    6. There will be a solution intake web form where SA submits solution (for MVP1 only web form later JIRA, Teams bot, SNOW ticket can be intakes)
>    7. EAs and SAs can download the AI agent reviewed ARB dossier prepared as a result of review
> 3. Provide a complete complete solution architecture diagrams with building blocks. 
> 4. Use the tech stack as local PostgreSQL DB, React UI frontend and Java REST API as backend with business logic
> 5. Keep the UI look n feel corporate vanilla
> 6. Create a deployable app using local Docker compose setup and working MVP1
> 7. The solution needs to be very simplistic as a prototype in order to demonstrate architecture governance as code and automation and how architecture can be more engineering oriented and speeds up delivery
> 8. Ask any questions for clarity do not assume.
> 9. I have the basic EA knowledgebase md files available which I will provide during setup
> 10. The app needs to show only SA intake form , AI agent review after submission and EA review screens with PDF dossier
> 11. Before starting the development prepare a plan for approval

## Entry 1 · Response (Claude)

**Actions taken**
- Read the case study `ArchCaseSt-VPD.pdf` in full (challenges 1 to 5, bonus transition paths, deliverables, evaluation criteria).
- Created this `activity.md`.
- Drafted `docs/PLAN.md`: scope, solution principles, context and container diagrams (Mermaid), workflow state and sequence diagrams, governance-as-code rule format (YAML), tollgate outcome logic (PASS / FAIL / EXCEPTION / INSUFFICIENT_INFO) with escalation, hash-chained evidence ledger and dossier contents, AI review agent with data quality, lineage, evaluation, oversight, monitoring and safety controls, data model, phased delivery plan, repository layout, implemented vs designed-only split.
- No code written, no repository created, nothing pushed, pending approval.

**Key proposals**
- Spring Boot 3 / Java 21 modular monolith, React + Vite SPA behind nginx, PostgreSQL 16 with Flyway, all in Docker Compose.
- Deterministic rules engine first, AI agent second (fact extraction from docs and diagrams plus KB conformance findings), EA as sole approver.
- CALM JSON parsed deterministically; image diagrams analysed by the AI agent as advisory.
- Pluggable LLM provider with a mock provider so the demo runs offline.

**Questions asked (awaiting answers)**
1. Where code should live (new private GitHub repo, local folder, or both).
2. LLM provider and key handling.
3. Authentication approach.
4. KB MD file structure and when they will be shared.
5. Who authors the starter YAML rules.
6. How CALM is supplied, and target CALM version.
7. Whether Admin needs a UI page in MVP1.
8. Synthetic demo example.
9. Local environment (OS, Docker, Java/Node versions).
10. Level of detail in activity.md.

---

## Entry 2 · 2026-12-03 13:31 · Prompt (FFIS-Founder)

> I have created a new repo at https://github.com/vijaydixitffis/dws-arch-cs

## Entry 2 · Response (Claude) · summary

Noted the repo as the code location (answer to question 1). Repository access to be connected when the build starts; nothing pushed before plan approval.

---

## Entry 3 · 2026-12-03 13:37 · Prompt (FFIS-Founder)

> 2. I will provide Gemini api key for AI review
> 3. Yes
> 4. Attached
> 5. Decide based on what KB files I provided
> 6.CALM 1.0 - I will ask you to create a test solution artefacts including a diagram later
> 7. Yes no admin features in MVP1
> 8 Yes
> 9 Mac, Yes
> 10. Summarize

Attachments: `architecture-review-taxonomy.md`, `ea-principles.md`, `ea-standards.md`, `integration-principles.md`, `ea-patterns.zip` (9 pattern files).

## Entry 3 · Response (Claude) · summary

- Analysed the KB: 70 EA principles, 38 integration principles, 40 standards, 149 patterns, and an 8-area ARB review taxonomy. The files share a consistent structure (ID headings, "Items to Verify" checklists, ARB weight table), so they will be loaded as-is with no reformatting. Copied them to `kb/`.
- Updated `docs/PLAN.md` to v0.2: decisions table, Gemini as the LLM behind a provider port (key in git-ignored `.env`, mock provider kept), KB-to-table mapping, ARB weight to severity mapping, intake form sections derived from the taxonomy, and a starter set of 16 YAML rules derived from Critical and High KB items. Admin has no UI in MVP1.
- Asked for plan approval to start Phase 0.

---

## Entry 4 · 2026-12-03 13:40 · Prompt (FFIS-Founder)

> Yes

## Entry 4 · Response (Claude) · summary

Plan v0.2 approved. Connected the repo `vijaydixitffis/dws-arch-cs` (saved to the project), committed the plan, activity log and KB to `main`, and started the build on branch `mvp1-build`.

---

## Entry 5 · 2026-12-03 13:40 · Prompt (FFIS-Founder)

> Commit the plans and activity as you develop

## Entry 5 · Response (Claude) · summary

Plan, activity log and code are committed and pushed at each milestone.

---

## Entry 6 · 2026-12-03 13:44 · Prompt (FFIS-Founder)

> SA should be able to submit/upload as many solution artefacts or as few documents/diagrams. The intake wizard should work with it

## Entry 6 · Response (Claude) · summary

Built the intake as a 9-step wizard. Only the solution name is required. The artefact step accepts zero or more files (MD, PDF, SVG, PNG/JPG, CALM JSON) by drag-and-drop. All structured sections are optional, because facts can also be extracted from the artefacts by the AI agent, and anything mandatory that is still missing comes back as INSUFFICIENT_INFO with a precise request to the SA.

---

## Entry 7 · 2026-12-03 13:56 · Prompt (FFIS-Founder)

> In order to get to mvp1 for demo reduce the test coverage for now and they will be dealt as open issues just after mvp1

## Entry 7 · Response (Claude) · summary

Reduced testing to a backend smoke test and an end-to-end run through the UI and Docker Compose. Deferred tests will be logged as GitHub issues.

---

## Entry 8 · 2026-12-03 14:00 · Prompt (FFIS-Founder)

> Ensure AI review is capable of issueing findings, issues, actions and ADRs as a result of review. You can use one table to keep the scope simple with result type column

## Entry 8 · Response (Claude) · summary

Added `result_type` (FINDING, ISSUE, ACTION, ADR) to the single `ai_finding` table with a `detail` JSON column for type-specific fields: issue impact; action owner, priority and due days; ADR alternatives, consequences and status. The Gemini prompt now asks for issues, actions and proposed ADRs, the mock reviewer derives them from rule outcomes, the UI shows them under filter chips (the EA can accept or reject ADRs), and the dossier lists each type in its own table.

---

## Entry 9 · 2026-12-03 14:04 · Prompt (FFIS-Founder)

> Prioratize the phase 8 sample submission than tests. Descope phase 9 for run guide. Try doing later pahses in parallel threads

## Entry 9 · Response (Claude) · summary

The sample submission run is now the priority. The run guide is cut to a short README quick start. The technical design write-up was handed to a parallel thread, which only adds files under `docs/`.

---

## Entry 10 · 2026-12-03 14:05 · Prompt (FFIS-Founder)

> Commit the sample solution and other md files

## Entry 10 · Response (Claude) · summary

Committed `samples/customer-onboarding/` (architecture MD, SVG diagram, CALM 1.0 JSON), the updated plan and this log. The sample's answer key was left out so that it stays hidden from the agent; it can be added on request.

---

## Entry 11 · 2026-12-03 14:06 · Prompt (FFIS-Founder)

> Once the development is done launch the app in local docker for me test it first hand

## Entry 12 · 2026-12-03 14:11 · Prompt (FFIS-Founder)

> I gave /Users/vijaykumardixit/work-root as folder to work but create a dws-cs folder there

## Entries 11-12 · Response (Claude) · summary

Launched MVP1 on the user's Mac using Remote Control: cloned branch `mvp1-build` into `work-root/dws-cs/dws-arch-cs`, created `.env` from the example, and ran `docker compose up -d --build`. The API health check is UP, the KB loaded 297 entries and the ruleset 17 rules, and the UI is at http://localhost:3000. The AI provider is the mock until a Gemini key is added. A local PostgreSQL was already using port 5432, so the app's database host port now defaults to 5433 (`DB_HOST_PORT`). Deferred tests are logged as GitHub issues #1 to #5.

---

## Entry 13 · 2026-12-03 14:20 · Prompt (FFIS-Founder)

> Give me link to .env file to update gemini api key

## Entry 13 · Response (Claude) · summary

Gave the path `/Users/vijaykumardixit/work-root/dws-cs/dws-arch-cs/.env`, how to set `GEMINI_API_KEY`, and `docker compose up -d api` to apply it. `.env` is git-ignored.

---

## Entry 14 · 2026-12-03 17:34 · Prompt (FFIS-Founder)

> Commit all the work and push to main branch

## Entry 14 · Response (Claude) · summary

Fast-forwarded `main` to the MVP1 build branch (code, governance rules, KB, sample submission, plan, technical design, activity log). `.env` and the sample answer key are not in the repository.
