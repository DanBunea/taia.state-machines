(ns taia.state-machines.state
  "Shared by the interpreter and invokes: where the state lives in the ctx, state
  paths and nodes, choosing among options, running an action."
  (:require
   [hyperfiddle.rcf :refer [tests]]))

(defn state-key-from-opts [opts]
  (or (:state-key opts) :_state))

(defn state-path
  "The current state as a path vector: :a → [:a], [:a :b] stays."
  [ctx opts]
  (let [state (get ctx (state-key-from-opts opts))]
    (if (coll? state)
      state
      [state])))

(defn- state-or-state-as-ls [state]
  (if (= 1 (count state))
    (first state)
    state))

(defn new-state
  "Where a target leads from `old-state-path`: a vector is absolute, a keyword
  replaces the last segment. A single-segment path collapses to its keyword."
  [old-state-path target]
  (if (coll? target)
    (state-or-state-as-ls target)
    (-> old-state-path
        drop-last
        (concat [target])
        vec
        state-or-state-as-ls)))

(defn state-node
  "The machine's map for the state at `path`."
  [machine path]
  (get-in machine (concat [:states] (interpose :states path))))

(defn has-multiple-options? [v]
  (and (vector? v)
       (every? coll? v)))

(defn first-matching-option
  "The first option whose :cond holds for `ctx` and `x` (or that has no :cond)."
  [options ctx x]
  (->> options
       (filter (fn [option]
                 (let [check-cond (:cond option)]
                   (or (nil? check-cond)
                       (check-cond ctx x)))))
       first))

(defn run-action
  "Runs `action` on `ctx` with `params` (through the :action-trace-fn in `opts`
  when there is one); no action → `ctx`."
  [opts action ctx [event params]]
  (let [action-trace-fn (:action-trace-fn opts)]
    (cond
      (nil? action)   ctx
      action-trace-fn (action-trace-fn event action ctx params)
      :else           (action ctx params))))

;;; Tests — state-key-from-opts

(tests
 "the :state-key given"
 (state-key-from-opts {:state-key :aa}) := :aa

 "none given: :_state"
 (state-key-from-opts {}) := :_state)
