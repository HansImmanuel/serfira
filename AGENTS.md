# Serfira

## Project docs are local only

The specs, ADRs, backlog and progress log live in `private-docs/`. That folder is excluded locally (`.git/info/exclude`) and is never committed, pushed or quoted in PRs: the repository is public. Read and update the files there as usual, but keep them out of every commit.

## No references to private docs in public work

Commit messages, branch names, PR titles and descriptions, code comments and the README must not cite the private docs: no ADR numbers, no spec sections, no old `T<n>` task numbers, no `private-docs/` paths. Readers of this repository cannot open them. Each pull request describes on its own what changed, why, and how it was verified.

One exception: a Jira ticket key (for example `SFA-42`) goes in the branch name, the PR title and the commit subject, the way a team links work to its tracker. The ticket itself is private, so the key is a label only: the PR description still explains the change in full, and code comments never carry ticket keys. A code comment states its reason in full instead of pointing to a document. References already in the code may stay.

## Agent skills

### Issue tracker

The backlog is the Jira project `SFA`, read and written through the Atlassian connector. Its ticket format and tracker operations are defined in `private-docs/agents/issue-tracker.md`. `private-docs/tasks.md` and `PROGRESS.md` are a read-only archive of the earlier work. GitHub is only used for branches and PRs.

### Triage labels

The five canonical triage roles, each label string equal to its name, recorded as a Jira label on the ticket. See `private-docs/agents/triage-labels.md`.

### Domain docs

Single-context: `GLOSSARY.md` and `private-docs/adr/` at the repo root. See `private-docs/agents/domain.md`.
