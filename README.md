# ARB AI Agent (MVP1)

An AI-assisted Architecture Review Board prototype that shows architecture governance as code: version-controlled rules, an automated tollgate, an AI review agent, the Enterprise Architect as the human approver, and a hash-chained evidence trail packaged into a downloadable ARB dossier (PDF).

## Quick start (macOS, Docker Desktop)

```bash
git clone https://github.com/vijaydixitffis/dws-arch-cs.git && cd dws-arch-cs
cp .env.example .env          # optional: add GEMINI_API_KEY for the real AI review
docker compose up -d --build
```

Open http://localhost:3000 and sign in with a demo user (password `password`):

| User | Role |
|---|---|
| `sa.alice`, `sa.raj` | Solution Architect: submits through the intake wizard |
| `ea.emma`, `ea.lead` | Enterprise Architect: reviews, decides, approves exceptions and ADRs |

Without `GEMINI_API_KEY` the agent uses a deterministic offline mock reviewer (keyword and regex heuristics). With a key it uses Gemini (`GEMINI_MODEL`, default `gemini-3.6-flash`) and reads PDFs and PNG/JPG diagrams natively.

Demo: sign in as `sa.alice`, choose New submission, enter a name, attach the three files in `samples/customer-onboarding/`, and submit. Then sign in as `ea.emma` to review and download the dossier.

## Repository map

| Path | What |
|---|---|
| `docs/PLAN.md` | Architecture, diagrams and delivery plan |
| `governance/rules/*.yaml` | Governance as code: the tollgate rules ([format](governance/README.md)) |
| `kb/` | EA knowledge base (principles, standards, patterns, review taxonomy), loaded into PostgreSQL at startup |
| `samples/` | Synthetic sample submission (architecture MD, SVG diagram, CALM 1.0 JSON) |
| `backend/` | Java 21 / Spring Boot REST API |
| `frontend/` | React (Vite) UI |
| `activity.md` | Prompt and response log |

Restart the `api` container after you edit rules or KB files: `docker compose restart api`.
