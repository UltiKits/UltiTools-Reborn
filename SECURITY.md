# Security Policy

[English](#reporting-a-vulnerability)

## Supported Versions

Only the **latest released version** receives security fixes. The
[Releases page](https://github.com/UltiKits/UltiTools-Reborn/releases/latest)
is authoritative: the version shown there is supported; earlier versions are not.

There are no maintained release branches, so a fix is delivered by upgrading
rather than by backporting. If you are running an older 6.x — or any 5.x —
please upgrade before reporting.

## Reporting a Vulnerability

**Please do not open a public issue for a security problem.** A public issue is
visible to everyone the moment you press submit, including the operators of
servers that have not been patched yet.

Use GitHub's private reporting instead:

> **Security** tab → **Report a vulnerability**
> <https://github.com/UltiKits/UltiTools-Reborn/security/advisories/new>

That channel is enabled on this repository, and only the maintainers can see
what you write there.

Include whatever you have: the affected version, what an attacker can actually
do, and the smallest set of steps that demonstrates it. A partial report is
still worth sending — please don't sit on something because it feels
incomplete.

### What to expect

- **A first response within 14 days.** That means an acknowledgement and an
  initial assessment, not necessarily a fix.
- **No promised fix deadline.** This project is maintained in spare time, and a
  date that gets missed is worse than no date at all. Once the report has been
  assessed you'll be told what the plan is.
- **Disclosure through a GitHub Security Advisory** once a fix has shipped.
- **Credit is yours to choose.** You can be named in the advisory or stay
  anonymous — say which you prefer when you report.

### Out of scope

These are real answers rather than brush-offs; reports in these categories will
be closed with a pointer back here.

- **Anything that requires server-operator privileges to trigger.** An operator
  can already run arbitrary commands, so a framework feature reachable only by
  an operator is not a privilege boundary.
- **Known advisories in upstream dependencies.** Those are tracked by
  Dependabot on this repository and handled there.
- **The UltiPanel service.** The panel backend is a separate system and is not
  part of this repository.
