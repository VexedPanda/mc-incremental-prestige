# Mc-incremental Prestige

NeoForge 1.21.1 mod for the [Mc-incremental](https://github.com/VexedPanda/Mc-incremental) modpack: the Prestige controller (change tracking, Prestige sweep, new Run area, world border, teleport), the EMC barrel and the EMC intake.

Design, vocabulary and decisions live in the pack repo: read its `GLOSSARY.md`, `docs/adr/` and `docs/pocs/poc-1.md` before changing behaviour, and use the glossary's terms in code and docs. This repo exists because of the pack's ADR-0003 (one repo per custom mod).

## Building

`./gradlew build` produces the jar in `build/libs/`. Requires Java 21 and access to `maven.neoforged.net` (blocked in some Claude Code cloud environments; CI builds it on every push and PR).

## Releases

Always release right away: as soon as a PR that changes the mod (anything that ships in the jar) is merged, release it and update the pack, without asking. Don't batch changes into a later release.

1. Dispatch the `Release` workflow on `main` with the next minor version (inputs: `version`, e.g. `v0.2.0`, and `ref`: `main`): `gh api -X POST repos/VexedPanda/mc-incremental-prestige/actions/workflows/release.yml/dispatches -f ref=main -f 'inputs[version]=v0.N.0' -f 'inputs[ref]=main'`. It tags the ref, builds the jar and attaches it to a GitHub release. Cloud sessions can't push tags or create releases directly, but can dispatch the workflow.
2. Once the release has its jar, update the pack (see the pack repo's `CLAUDE.md`, "Pack layout"): `packwiz url add "Mc-incremental Prestige" <jar URL> --meta-name mcincremental-prestige`, `packwiz refresh`, run `scripts/smoke-test.sh`, then open and merge the pack PR.

## Pull requests

This is a vibe-coded project: merge PRs yourself as soon as they're pushed and CI is green, without waiting for review. Open them ready for review (not draft) and squash-merge them into `main`.
