# CLAUDE.md — taia.state-machines

Plain deps.edn library: a hierarchical state machine as a data literal, interpreted by one pure
`transition` fn. Published as `io.github.danbunea/taia.state-machines`. Extracted from taia.ds
(`../taia.ds`, `components/state-machines`), which will depend on it.

## Commands

```shell
bb dev           # nREPL with dev/ + test/ on the classpath and RCF enabled
bb test          # Kaocha + RCF inline tests (clojure -M:test)
bb coverage      # under Cloverage → target/coverage/index.html
bb format        # cljfmt fix   (bb format:check to verify)
bb jar           # target/taia.state-machines-<version>.jar (`version` in build.clj; :version "x.y.z" for a local build)
bb install       # jar + install into ~/.m2
bb deploy        # jar + deploy to Clojars (CLOJARS_USERNAME / CLOJARS_PASSWORD)
```

A release: bump `version` in `build.clj`, pin it in the README, give it a `## <version> — <date>`
heading in the CHANGELOG, commit, tag `v<version>` on that commit and push the tag, then `bb deploy`.
`deploy` refuses to run until all of that agrees (cljdoc reads the README and `doc/` from the tag).

## Layout

- `src/taia/state_machines/core.cljc` — the public API: Malli-instrumented `transition`, the
  schemas, `make-machine-testable`.
- `transition.cljc` — `transition` (a macrostep): a loop over steps; when a step enters a state
  with an `:invoke`, runs its `:src` (the only side effect) and steps again with the event it
  raises. `step.cljc` — one transition (a microstep), pure, as a `->` pipeline over a step map:
  `current-state` → `find-handler` (`:on-done` / `:on-error`: the state's `:invoke`; any other
  event: machine/state `:on`) → `run-action` → `move-to-target` → `{:ctx … :entered …}` (`:entered` nil when
  it stayed). `invoke.cljc` — `invoke-event`: `:src` → `[:on-done r]` / `[:on-error ex-data]`. `state.cljc` — helpers (state key, paths, nodes, options, actions, `entered-invoke`).
  `flow.clj` — `machine-flow`: the same `step/step` and `invoke-event` as two core.async flow
  procs instead of a loop (JVM only; core.async is an `:optional` dep, flow only in its alphas).
  `domain.cljc` — Malli schemas.
  `mock_helpers.clj` — `make-machine-testable`. `test_helpers.cljc` — `test-machine`.
- `test/taia/state_machines/transition_test.cljc` — integration tests: real machines through
  `transition` (the machine semantics end to end). `flow_test.clj` — the same through a running
  flow, checked against `transition`. Not in the jar.
- `dev/dev.clj` — enables RCF; `dev/user.clj` requires it at REPL start. Not in the jar.
- `README.md` is the user documentation (cljdoc tree in `doc/cljdoc.edn`).

## Conventions

- Tests are RCF `(tests …)` blocks (no `deftest`): unit tests inline in `src`, one fn each with its
  collaborators spied (`spy.core` in `with-redefs`); integration tests in `test/`. Both are Kaocha
  test paths.
  Values bound with `def`, assertions top-level. rcf and spy are runtime deps because of this.
- Keep it application-agnostic: nothing about Datastar, HTTP or UI here.

## Git

- Never add a `Co-Authored-By:` trailer (or any other Claude / AI attribution line) to commit
  messages or pull request descriptions.
