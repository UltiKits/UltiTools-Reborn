# CI test distribution

JUnit discovers top-level suites in the compiled test tree using Surefire's default
file patterns. The three workers independently generate the same inventory. The
first also runs Maven verification, including packaging, japicmp and root integration
tests. The second runs the isolated tag in a fresh JVM and checks CJK scope.
The aggregate compiles only production classes, checks regular and isolated
Surefire XML against the inventory and applies the existing coverage check to
all JaCoCo sessions.

To update the 100 slowest classes, unpack a complete `test-results` artifact and run
`python3 -I .github/scripts/ci_shards.py refresh path/to/unpacked/test-results`
from the repository root. Review the changes to `unit-times.json`. Other classes
use the mean of the remaining durations. Removed names have no effect. Stale times
can change the balance but cannot add or remove a suite.

The Paper workers divide Failsafe executions from the test kit POM. The first also
runs demo verification and the listener probe. The aggregate checks execution
directories as well as class names because two runs share a test class. Only suite
identifiers and counts leave the workers. Python workers split discovered tests by
module to keep fixtures together and report the individual test IDs actually run.
Each aggregate checks every worker result, even on the documentation fast path.

The normal workflow defines 15 jobs. After queue classification, at most ten
workers run together. Each aggregate replaces at least two finished workers.
Two PRs can fill all 20 slots and can queue if other workflows share them.
Release preparation still uses a single full Maven verification.
