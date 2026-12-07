# Serfira

## Project docs are local only

The specs, ADRs, backlog and progress log live in `private-docs/`. That folder is excluded locally (`.git/info/exclude`) and is never committed, pushed or quoted in PRs: the repository is public. Read and update the files there as usual, but keep them out of every commit.

## Agent skills

### Issue tracker

The backlog is `private-docs/tasks.md` (T-numbered tasks per sprint); GitHub is only used for branches and PRs. See `private-docs/agents/issue-tracker.md`.

### Triage labels

The five canonical triage roles, each label string equal to its name, recorded as a `Triage:` line on a task. See `private-docs/agents/triage-labels.md`.

### Domain docs

Single-context: `GLOSSARY.md` and `private-docs/adr/` at the repo root. See `private-docs/agents/domain.md`.
