# Shellcase

*Your development environment, in your pocket.*

Shellcase is a planned Android app for working on Git repositories directly on your phone. The goal is to open a project, start a Codex task in T3 Code, run tests in a terminal, and review the diff from the same device.

**Status** · Early design. There is no installable APK yet.

## How it will work

- [Termux](https://github.com/termux/termux-app) provides a native Android shell, Git, and development tools.
- The [T3 Code](https://github.com/pingdotgg/t3code) server runs on the phone and listens on localhost.
- [Codex](https://github.com/openai/codex) works in the local checkout alongside the tools you use in the terminal.

The phone hosts the workspace and runs commands without a PC or virtual machine. Using OpenAI-hosted models still requires an internet connection.

## First milestone

Complete one end-to-end task on an ARM64 Android phone. Clone a repository, ask Codex to make a change through T3 Code, run the tests, then inspect and commit the diff. Once that works reliably, package setup and startup into the app.
