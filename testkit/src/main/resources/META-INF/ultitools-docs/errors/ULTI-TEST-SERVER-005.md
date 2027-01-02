# ULTI-TEST-SERVER-005: Paper download did not match the SHA-256 checksum

The test kit does not start or cache these bytes. Retry the download. If the mismatch persists, check the [Paper download service](https://docs.papermc.io/misc/downloads-service/) for the reported build; do not override the expected checksum.

If you set a server URL with `#sha256=` in `ultitools.test.paperServer`, the file at that address is not the one you named. Compare the value with the checksum its publisher gives, and change it only after you know why the file differs. For a local JAR, the file changed while the test kit read it: run the test again when nothing writes to it.
