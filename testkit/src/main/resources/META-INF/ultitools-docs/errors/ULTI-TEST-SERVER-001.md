# ULTI-TEST-SERVER-001: Mojang’s EULA was not explicitly accepted

The kit did not download or start Paper and does not write EULA acceptance on behalf of a test author. Read the [Mojang EULA](https://aka.ms/MinecraftEULA). If you agree, set `-Dultitools.test.acceptMojangEula=true` or `ULTITOOLS_ACCEPT_MOJANG_EULA=true` in the environment running the tests. Without consent the class is skipped by default; with `-Dultitools.test.requireServerTests=true` it fails setup instead.
