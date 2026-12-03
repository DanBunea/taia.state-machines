# Changelog

## 0.1.3 — 2026-12-03

Extracted from taia.ds 0.5.0 (`components/state-machines`). Moving over from it:

- Namespaces: `taia.ds.state-machines.interface` → `taia.state-machines.core`,
  `taia.ds.state-machines.interface.test-helpers` → `taia.state-machines.test-helpers`.
- An invoke runs when a transition takes a target into its state, not whenever the machine ends
  up there: an event handled in an invoking state without a target, or one it does not handle, no
  longer runs its `:src` again (a self-target still does: a retry).
- `:on-done` and `:on-error` are reserved event names, always answered from the current state's
  `:invoke`.
