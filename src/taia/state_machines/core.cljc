(ns taia.state-machines.core
  (:require
   [taia.state-machines.transition :as transition]
   #?(:clj [taia.state-machines.domain :as domain])
   #?(:clj [taia.state-machines.mock-helpers :as mock-helpers])
   #?(:clj [malli.experimental :as mx])))

#?(:clj
   (do
     (def MachineDefinition
       "Malli schema for a machine definition map (:id, :initial, :states, :on)."
       domain/MachineDefinition)
     (def Event
       "Malli schema for a transition event tuple [event-keyword params-map]."
       domain/Event)
     (def TransitionOpts
       "Malli schema for transition options (:state-key, :trace-fn, :action-trace-fn)."
       domain/TransitionOpts)
     (def Context
       "Malli schema for the context map flowing through transitions (state + :memory)."
       domain/Context)))

#?(:clj
   (mx/defn transition :- domain/Context
     "Runs a state machine transition. Returns the updated context map containing
      the new state (under a configurable key, :_state by default) and :memory.
      The :invoke key is always stripped from the result.
      An event the machine handles nowhere is not an error: it logs a warning
      (\"Event … not found! … don't exist in machine: <id>\") and returns the
      context unchanged."
     ([machine :- domain/MachineDefinition
       from-state :- domain/Context
       [event-name event-params] :- domain/Event]
      (transition/transition machine from-state [event-name event-params]))
     ([machine :- domain/MachineDefinition
       from-state :- domain/Context
       [event-name event-params] :- domain/Event
       opts :- domain/TransitionOpts]
      (transition/transition machine from-state [event-name event-params] opts)))

   :cljs
   (defn transition
     "Runs a state machine transition. Returns the updated context map containing
      the new state (under a configurable key, :_state by default) and :memory.
      An event the machine handles nowhere logs a warning and returns the
      context unchanged."
     ([machine from-state [event-name event-params]]
      (transition/transition machine from-state [event-name event-params]))
     ([machine from-state [event-name event-params] opts]
      (transition/transition machine from-state [event-name event-params] opts))))

#?(:clj
   (def make-machine-testable
     "Replaces named fn values in a machine with their vars so with-redefs can intercept them in tests."
     mock-helpers/make-machine-testable))
