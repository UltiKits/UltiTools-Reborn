## Accepted issue

<!--
If you are adding a new feature or public API, including one in the test kit, enter the issue labeled design:accepted (e.g. #1234). Only the project owner can skip this.
For a change that needs no accepted design, such as a bug fix or documentation, write N/A and why.
See CONTRIBUTING.md for the design-first policy and for who can write large features.
-->

## Issue closure

<!--
Required for every PR. List the open issues this PR actually closes, one per line, e.g. Closes #123.
An accepted design issue may be different from the issue this PR closes.
After merge, confirm the issues closed and the project board reflects the merge.
-->

## What and why

<!-- Explain what changes and why. Write the PR title and body in English only. -->

## Threat model

<!-- Describe affected trust boundaries, risks, and mitigations, or explain why none apply. -->

## Tests

<!-- The commands you ran and what they actually reported. Paste the counts, not "tests pass". -->

UAT: <!-- Write required or not required, then an em dash and a reason. -->
Breaking: <!-- Write none, or explain the breaking change. -->
Docs: <!-- Write none, or link to the documentation update. -->

## AI use

<!-- Name the AI tools you used and the parts they wrote, or write None. If this is an automated account, say so. -->

## Checklist

<!-- Delete any line that does not apply. -->

### For every contributor

- [ ] Targets `main`; releases are marked by tags
- [ ] Line endings preserved per file (`file <path>` before and after; this tree is mixed CRLF/LF)
- [ ] Comments and Javadoc under `src/main` are English only, and nothing was added to `.github/cjk-allowlist.txt`

### Maintainer completes before merge

External contributors can leave this group unchecked.

- [ ] Documentation synced in `UltiTools-Dev-Doc` (branch `alpha`) if documented behaviour changed
- [ ] `maintainers/features/` and `maintainers/uat/` updated for every feature change in this PR, or N/A with the reason
