# PocketShulker

A Paper 26.3 plugin (Java 25) that opens shulker boxes from the hand without duplicating items.
Built to the paper-plugin-playbook conventions.

## Commands

```bash
./gradlew build        # compile, Checkstyle, unit tests, jar
./gradlew test         # unit tests only; check the result count, not just the exit status
./gradlew runServer    # a Paper 26.3 dev server with the plugin installed
```

## Layout

One Gradle project, no modules. `buildSrc` holds the `pocketshulker-conventions` plugin (toolchain,
compiler flags, JUnit, Checkstyle). Every version is in `gradle/libs.versions.toml`; the project
version is in `gradle.properties`. Nothing is bundled, so there is no Shadow.

## Design

Read `docs/superpowers/specs/2026-12-02-pocketshulker-design.md` before changing behaviour. The
plan being executed is `docs/superpowers/plans/2026-12-02-pocketshulker.md`.
