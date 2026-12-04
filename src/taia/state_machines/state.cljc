(ns taia.state-machines.state
  "Used by the steps: where the state lives in the ctx, state paths and nodes,
  choosing among options, running an action."
  (:require
   [hyperfiddle.rcf :refer [tests]]
   [spy.core :as spy]))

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

(defn entered-invoke
  "The :invoke of the state a step (`{:ctx … :entered …}`) entered; nil when it
  entered none: it stayed, even in a state with an :invoke (that invoke already
  ran when the state was entered)."
  [machine {:keys [ctx entered]} opts]
  (when entered
    (:invoke (state-node machine (state-path ctx opts)))))

;;; Tests — state-key-from-opts

(tests
 "the :state-key given"
 (state-key-from-opts {:state-key :aa}) := :aa

 "none given: :_state"
 (state-key-from-opts {}) := :_state)

;;; Tests — state-path

(tests
 "a keyword state: a one-segment path"
 (state-path {:_state :A} {}) := [:A]

 "a nested state stays a path, under the :state-key given"
 (state-path {:state [:C :C1]} {:state-key :state}) := [:C :C1])

;;; Tests — new-state

(tests
 "a keyword target replaces the last segment: a sibling"
 (new-state [:C :C1] :C2) := [:C :C2]

 "a keyword target from a flat state"
 (new-state [:A] :B) := :B

 "a vector target is absolute"
 (new-state [:C :C1] [:D :D1]) := [:D :D1]

 "a single-segment vector collapses to its keyword"
 (new-state [:C :C1] [:B]) := :B)

;;; Tests — state-node

(tests
 "a flat state's map"
 (state-node {:states {:A {:on {:GO :B}}}} [:A]) := {:on {:GO :B}}

 "a nested state's map"
 (state-node {:states {:C {:states {:C1 {:invoke {:src :s}}}}}} [:C :C1]) := {:invoke {:src :s}}

 "a state the machine does not have: nil"
 (state-node {:states {}} [:X]) := nil)

;;; Tests — has-multiple-options?

(tests
 "a vector of maps: options"
 (has-multiple-options? [{:target :A} {:target :B}]) := true

 "a vector of keywords is a path, not options"
 (has-multiple-options? [:C :C1]) := false

 "a map or a keyword: not options"
 (has-multiple-options? {:target :A}) := false
 (has-multiple-options? :A) := false)

;;; Tests — first-matching-option

(tests
 "the first whose :cond holds, each :cond called with ctx and x"
 (-> [{:target :X :cond (fn [_ _] false)}
      {:target :Y :cond (fn [ctx x] (= [ctx x] [{:a 1} {:p 1}]))}
      {:target :Z}]
     (first-matching-option {:a 1} {:p 1})
     :target)
 := :Y

 "one with no :cond always holds"
 (first-matching-option [{:target :X :cond (fn [_ _] false)}
                         {:target :Z}]
                        {}
                        {})
 := {:target :Z}

 "none holding: nil"
 (first-matching-option [{:target :X :cond (fn [_ _] false)}]
                        {}
                        {})
 := nil)

;;; Tests — run-action

(tests
 "no action: the ctx as it is"
 (run-action {} nil {:a 1} [:GO {}]) := {:a 1}

 "the action, with the ctx and the event's params"
 (run-action {}
             (fn [ctx params] (assoc ctx :p params))
             {:a 1}
             [:GO {:x 1}])
 := {:a 1 :p {:x 1}})

(tests
 ":action-trace-fn runs in place of the action, with the event name, the action, the ctx and the params"
 ;; defs because identity matters: the spy is asserted with this very action
 (def ^:private action (fn [ctx _] ctx))
 (def ^:private trace (spy/stub {:traced true}))
 (run-action {:action-trace-fn trace} action {:a 1} [:GO {:x 1}])
 := {:traced true}
 (spy/called-once-with? trace :GO action {:a 1} {:x 1}) := true)

;;; Tests — entered-invoke

(tests
 "a step that entered a state with an :invoke: that invoke"
 (entered-invoke {:states {:B {:invoke {:src :s}}}} {:ctx {:_state :B} :entered :B} {})
 := {:src :s}

 "a nested state, under the :state-key given"
 (entered-invoke {:states {:C {:states {:C1 {:invoke {:src :s}}}}}}
                 {:ctx {:st [:C :C1]} :entered [:C :C1]}
                 {:state-key :st})
 := {:src :s}

 "a step that entered a state without an :invoke: nil"
 (entered-invoke {:states {:B {}}} {:ctx {:_state :B} :entered :B} {}) := nil

 "a step that stayed in a state with an :invoke: nil"
 (entered-invoke {:states {:B {:invoke {:src :s}}}} {:ctx {:_state :B} :entered nil} {}) := nil)
