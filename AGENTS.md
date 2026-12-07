# Serfira

## Project docs are local only

The specs, ADRs, backlog and progress log live in `private-docs/`. That folder is excluded locally (`.git/info/exclude`) and is never committed, pushed or quoted in PRs: the repository is public. Read and update the files there as usual, but keep them out of every commit.

## No references to private docs in public work

Commit messages, branch names, PR titles and descriptions, code comments and the README must not cite the private docs: no ticket numbers, no ADR numbers, no spec sections, no `private-docs/` paths. Readers of this repository cannot open them. Each pull request describes on its own what changed, why, and how it was verified. A code comment states its reason in full instead of pointing to a document. References already in the code may stay.

## Agent skills

### Issue tracker

The backlog is `private-docs/tasks.md`; its ticket format and tracker operations are defined in `private-docs/agents/issue-tracker.md`. GitHub is only used for branches and PRs.

### Triage labels

The five canonical triage roles, each label string equal to its name, recorded as a `Triage:` line on a task. See `private-docs/agents/triage-labels.md`.

### Domain docs

Single-context: `GLOSSARY.md` and `private-docs/adr/` at the repo root. See `private-docs/agents/domain.md`.
