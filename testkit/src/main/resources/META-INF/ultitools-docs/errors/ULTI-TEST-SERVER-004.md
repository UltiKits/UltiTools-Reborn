# ULTI-TEST-SERVER-004: Could not prepare the pinned Paper cache

On a cold cache, allow access to [Paper Fill](https://docs.papermc.io/misc/downloads-service/) at `fill.papermc.io`, the artifact host returned by Fill (currently `fill-data.papermc.io`), and the Mojang server JAR at `piston-data.mojang.com`. Fill must provide `server:default` and its SHA-256 for the reported build. If the diagnostic names `bundle.log`, read it for Paperclip's output. Check that `~/.cache/ultitools-testkit/paper/` is readable and writable.

If you set `ultitools.test.paperServer`, check its value too. For a version with a build, such as `26.3-258`, Paper must have published that build. For a server URL, open the address in a browser; an old build may have been removed.

A warm Paper cache reuses the verified launcher and prepared bundle; it does not need Fill or the Mojang server download. Every fresh run still needs Paper's configured Maven Central mirror (default `maven-central.storage-download.googleapis.com`) for the framework runtime libraries. That resolution counts against `startupTimeoutSeconds`; cache preparation does not.

`-Dultitools.test.paperDownloadIdleTimeoutSeconds=30` bounds the wait for HTTP headers or the next body bytes, not the total transfer. `-Dultitools.test.paperCacheLockTimeoutSeconds=600` bounds the total lock wait; if it expires, check for another test process using the reported `download.lock`. `-Dultitools.test.paperBundleTimeoutSeconds=180` bounds initial bundle preparation. These are defaults; override them with positive integers in seconds if needed.
