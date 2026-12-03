# Governance as Code

Each file in `rules/` is one machine-readable tollgate rule, version-controlled and reviewed by pull request.

| Field | Meaning |
|---|---|
| `id`, `version` | Stable rule id and semantic version. Change the content, bump the version: every assessment records `id@version` and the file hash. |
| `kb_refs` | Knowledge base entries (principles, standards) the rule enforces. |
| `severity` | `BLOCKING` (from ARB weight Critical), `MAJOR` (High), `MINOR` (Medium), `ADVISORY` (Low). |
| `mandatory` | If true, `INSUFFICIENT_INFO` sends the submission back to the SA before EA review. |
| `applies_when` | Optional condition; false gives `NOT_APPLICABLE`. |
| `inputs` | Facts required to evaluate; missing or low-confidence facts give `INSUFFICIENT_INFO`. |
| `check` | Condition tree: `all_of`, `any_of`, `not`, `each` (with `where` and `require`), and leaves `{fact, op, value}`. Operators: `not_empty`, `present` (inside `each`: a missing field is a FAIL rather than unknown), `equals`, `is_true`, `in`, `not_in`, `gte`, `lte`, `matches`. |
| `on_fail` | Message (`{{failing}}` lists failing values), whether an exception may be requested, and its maximum duration. |
| `escalation` | `outcomes` that flag the submission and the role it goes `to` (EA Lead). |

Outcomes: `PASS`, `FAIL`, `INSUFFICIENT_INFO`, `NOT_APPLICABLE`, and `EXCEPTION` (a `FAIL` covered by an EA-approved, time-bound exception).

Evaluation uses three-valued logic: missing information is never silently passed or failed.
