---
inclusion: always
---

# Development Workflow

`private-docs/tasks.md` is the only backlog. Tracker operations (create, claim, close, open question) are defined in `private-docs/agents/issue-tracker.md`. Do not create GitHub issues, `.scratch/` files, or Kiro specs (`.kiro/specs/`) for backlog work. They would duplicate `tasks.md`.

## Pick the workflow by task state

1. **Fully specified task** (has Scope, Business Rules, Acceptance Criteria, Tests, no open `A-n` dependency): implement it directly. Read the task and everything it cites first. Write test-first for financial rules, invariants, and engines (`/tdd`).
2. **Task with an open or fuzzy decision**: run `/grill-with-docs` first. Record each answer in its authoritative doc or ADR and resolve the `A-n` row. Then it becomes type 1. If the decision changes a documented business rule, stop and confirm with the user (`00-core`).
3. **Unplanned work** (a "Later sprints" row or a new feature): grill it, then write the tasks into the backlog in its ticket format. Implement only after the user approves the tasks.
4. **Bug or failing test**: `/diagnosing-bugs`. If the fix needs more than a small change, add a task for it.

## Session rules

- One task per session and one branch per task. Claim it (`Status: IN PROGRESS`) before the first code change. A task delegated to a workflow is checked out on its own branch off `main` before any edit (see `95-delegation.md`).
- Respect `Dependencies:`. Never start a task whose dependencies are not `DONE` or resolved. Say which one blocks it.
- Before declaring done: narrowest tests, then the full `./gradlew test`, then `./gradlew check`. Close the task per `issue-tracker.md`: implementation note with the verification counts, Completed Work, Current Project State, and `PROGRESS.md`.
- Finish on the branch, not on `main`: commit the verified work to the task branch, then open a pull request against `main` (`/pr` for the body) rather than merging directly. The branch name, PR title and commit subject start with the Jira ticket key when the task has one (`SER-42-contract-credit`, `SER-42: …`). Beyond that key, commit messages and the PR body describe the change in their own words and cite no private doc (no ADR numbers or spec sections, see `AGENTS.md`). For a delegated workflow the branch-and-PR flow is mandatory and owned by the workflow (`95-delegation.md`). `/code-review` against `main` with the task section as the spec may run before the PR, unless a workflow's own review loop already gated the change.
- New domain terms go in `GLOSSARY.md`. Significant decisions go in a new ADR.
