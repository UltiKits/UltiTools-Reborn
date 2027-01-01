# Framework config.yml fixtures (plan 17-66)

Each file is the `config.yml` entry of a released `com.ultikits:UltiTools-API` jar, copied as bytes with
`unzip -p <jar> config.yml > config-<version>.yml` (2026-10-05). `FrameworkConfigMigrationGateTest` runs the framework's
start-up migration on each and requires every original line to keep its bytes (UltiKits/UltiTools-Reborn#605).
Jars: 6.2.0, 6.2.1, 6.2.2, 6.2.4 and 6.2.5 from the local Maven repository backup
`evidence/phase-17/fixtures/config-fixture/m2-backup/<version>/`; 6.2.3 from Maven Central
(`repo1.maven.org/maven2/com/ultikits/UltiTools-API/6.2.3/`, SHA-1 matching the published `.jar.sha1`).
The directory is marked `-text` in `.gitattributes`, so no checkout converts line endings.

| Fixture | Version | Jar SHA-256 | Fixture SHA-256 |
|---|---|---|---|
| `config-6.2.0.yml` | 6.2.0 | `68ecdfe1e7129331a234b45099b3bef5b997a2cb95367db1c3e865d16c4a7930` | `804d989c2799f38fc3a3f3a585ab318389e0881984d62c0cb16af1cae63d23de` |
| `config-6.2.1.yml` | 6.2.1 | `0849afc3f4be257b762c74d0e143cca29f4e75d4e8b2fb3354686f3035ad6af7` | `804d989c2799f38fc3a3f3a585ab318389e0881984d62c0cb16af1cae63d23de` |
| `config-6.2.2.yml` | 6.2.2 | `95aec3008f3f67f2f6c69729dc3360ec771846248ca2085b2e8e6e04b4a9b1ac` | `804d989c2799f38fc3a3f3a585ab318389e0881984d62c0cb16af1cae63d23de` |
| `config-6.2.3.yml` | 6.2.3 | `cfeda0b9ddca957a808b4ca2ac3484263c3ea132f8adb8a34231647b52b1e065` | `e2385d3a477a8a6ca9eed2d5742c43c999d8cc58c0f7535bf2ddee6a7ef6ac29` |
| `config-6.2.4.yml` | 6.2.4 | `3f53e7cd4f8d4f8185fce4f34ca01f72ec0b3a9da5a28b5326804dfead1791ad` | `e2385d3a477a8a6ca9eed2d5742c43c999d8cc58c0f7535bf2ddee6a7ef6ac29` |
| `config-6.2.5.yml` | 6.2.5 | `e0daa4e27fb7228ae4be5c5de3d3b1c04c858c61d904af05ee924c4fb8f93b74` | `e2385d3a477a8a6ca9eed2d5742c43c999d8cc58c0f7535bf2ddee6a7ef6ac29` |
| `config-7.0.0.yml` | 7.0.0 | `7a8f0b36fd385ff93840bc9fcfa2142b8d64d724caf5e70ab7eb63db5e42ebe3` | `ccc4577c4cba4f66a15ccf834e191f93fb30235860d8ff225ecce4b972af4122` |
| `config-7.10.0.yml` | 7.10.0 | `5398c622039c02befd451b4548513180fc5be1dfb6c3e31e8ad3d10d07962317` | `6bca4ea67d0760f51e5effeb696c4c167b747b3d742e221fef917a1b1c24b9f0` |
| `config-7.14.1.yml` | 7.14.1 | `7ea54f5ed65272f0ad714a12536d5ef6740ce44158287f938ed27c43df6c2191` | `0efc9dae6c3dbaeca8def64bdbf162b172934e1407916c0602d1a3e705bb31ba` |
| `config-7.16.0.yml` | 7.16.0 | `c1cab6f6d77c96c75205b4282d4f041193e83c49e8350eae7f76499ac1783628` | `1c79b1d03059c60a203c472ad926ec48c1cd3b638154da502152d5af049b0c68` |

6.2.0 … 6.2.2 ship one file (no `ultipanel` section) and 6.2.3 … 6.2.5 another (`ultipanel.logging.error-reporting`);
the fixtures are kept per version so each release is measured by name.

7.14.1 is from Maven Central. It is the last release without a `dialog-panel` section and is used by
`DialogPanelConfigMigrationTest` (#2392).

7.0.0, 7.10.0 and 7.16.0 are from Maven Central and are used by `FrameworkConfigMissingSettingsTest` (#2405).
