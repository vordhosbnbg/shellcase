# Shellcase release policy

- Keep `version.properties` unchanged during ordinary development. Add user-visible changes to `## Unreleased` in `CHANGELOG.md`. Internal refactors, tests and documentation alone need no entry or version bump.
- For a requested release, recommend a patch for compatible fixes or a minor for new capabilities. Before 1.0, use a minor for breaking changes and document the migration. Reserve 1.0 for an explicit stability decision. After 1.0, breaking changes require a major.
- Prepare releases with `./scripts/release patch|minor|major` as described in [the release guide](docs/releases.md). The command updates both version fields, runs checks, commits and creates an annotated local tag. Keep the Cortex, T3 and Codex version pins independent.
- Push a release tag or publish artifacts only when explicitly requested. Never move a published tag or commit signing keys.
