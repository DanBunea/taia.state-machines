(ns taia.state-machines.step
  "One transition (a microstep), pure: from the current state, the handler for
  the event, its action, its target. Whether the state it entered has an invoke
  to run is `transition`'s business."
  (:require
   [hyperfiddle.rcf :refer [tests]]
   [spy.core :as spy]
   [taia.state-machines.state :as state]))

(defn warn [text]
  (println ::warn text))

(defn- warn-if-nil [text value]
  (when (nil? value) (warn text))
  value)

(defn assoc-current-state
  "Adds :path (the current state as a path) and :bare-ctx (the ctx actions and
  conds see: without the state key and :invoke)."
  [{:keys [ctx opts] :as step}]
  (assoc step
         :path (state/state-path ctx opts)
         :bare-ctx (dissoc ctx (state/state-key-from-opts opts) :invoke)))

(defn- event-states-on-path [path event-name]
  (concat [:states] (interpose :states path) [:on event-name]))

(defn- event-handler
  "An external event's handler: the machine's :on, then the current state's :on;
  among several options the first whose :cond holds. Warns when there is none."
  [{:keys [machine path bare-ctx] [event-name event-params] :event}]
  (let [on-path [:on event-name]
        states-path (event-states-on-path path event-name)
        found (or (get-in machine on-path)
                  (get-in machine states-path))]
    (if (state/has-multiple-options? found)
      (warn-if-nil
       (str "No matching condition for the event " event-name ". Event params " (prn-str event-params) ". Machine: " (prn-str machine))
       (state/first-matching-option found bare-ctx event-params))
      (warn-if-nil
       (str "Event " event-name " not found!. Event params " (prn-str event-params) ". Paths: " (prn-str on-path)  " or " (prn-str states-path) " don't exist in machine: " (:id machine))
       found))))

(defn- invoke-handler
  "An invoke's :on-done / :on-error handler, from the current state's :invoke;
  among several options the first whose :cond holds for (ctx, result). None is
  fine: the step stays."
  [{:keys [machine path bare-ctx] [event-name result] :event}]
  (let [handlers (get-in (state/state-node machine path) [:invoke event-name])]
    (if (state/has-multiple-options? handlers)
      (state/first-matching-option handlers bare-ctx result)
      handlers)))

(def invoke-events
  "The events an invoke raises; reserved: they are answered from the current
  state's :invoke, never from an :on."
  #{:on-done :on-error})

(defn assoc-handler
  "Adds :handler — for an invoke's :on-done / :on-error from the current state's
  :invoke, for any other event from the machine's / state's :on."
  [{[event-name] :event :as step}]
  (assoc step :handler (if (invoke-events event-name)
                         (invoke-handler step)
                         (event-handler step))))

(defn assoc-action-result
  "Adds :new-ctx: the handler's action applied to :bare-ctx (no action → as is)."
  [{:keys [opts handler bare-ctx event] :as step}]
  (assoc step :new-ctx (state/run-action opts
                                         (when (map? handler) (:actions handler))
                                         bare-ctx
                                         event)))

(defn move-to-target
  "Sets :ctx to where the handler leads and :entered to the state moved into —
  nil when the handler has no target (it stays) or there is no handler (the ctx
  is left as it was)."
  [{:keys [ctx opts path handler new-ctx] :as step}]
  (let [state-key (state/state-key-from-opts opts)
        target (if (map? handler) (:target handler) handler)]
    (cond
      (nil? handler) (assoc step :entered nil)
      (nil? target)  (assoc step
                            :ctx (merge {state-key (state/new-state path (get ctx state-key))} new-ctx)
                            :entered nil)
      :else          (let [entered (state/new-state path target)]
                       (assoc step
                              :ctx (merge {state-key entered} new-ctx)
                              :entered entered)))))

(defn step
  "One transition: {:machine :ctx :event [name params] :opts} →
  {:ctx new-ctx :entered state-or-nil}. Pure: no :src runs here."
  [step-map]
  (-> step-map
      assoc-current-state
      assoc-handler
      assoc-action-result
      move-to-target
      (select-keys [:ctx :entered])))

;;; Tests — current-state

(tests
 "the state as a path, and the ctx without the state key and :invoke"
 (assoc-current-state {:ctx {:_state [:C :C1] :invoke {:src :x} :a 1}
                       :opts {}})
 := {:ctx {:_state [:C :C1] :invoke {:src :x} :a 1}
     :opts {}
     :path [:C :C1]
     :bare-ctx {:a 1}}

 "a keyword state, under the :state-key given"
 (assoc-current-state {:ctx {:state :A :a 1}
                       :opts {:state-key :state}})
 := {:ctx {:state :A :a 1}
     :opts {:state-key :state}
     :path [:A]
     :bare-ctx {:a 1}})

;;; Tests — find-handler, for an event sent to the machine

(tests
 "the machine's :on wins over the state's"
 (-> {:machine {:on {:GO :X}
                :states {:A {:on {:GO :Y}}}}
      :path [:A] :bare-ctx {} :event [:GO {}]}
     assoc-handler
     :handler)
 := :X

 "the current state's :on"
 (-> {:machine {:states {:A {:on {:GO {:target :B}}}}}
      :path [:A] :bare-ctx {} :event [:GO {}]}
     assoc-handler
     :handler)
 := {:target :B}

 "a nested state: the leaf's :on"
 (-> {:machine {:states {:C {:states {:C2 {:on {:GO :C3}}}}}}
      :path [:C :C2] :bare-ctx {} :event [:GO {}]}
     assoc-handler
     :handler)
 := :C3

 "options: the first whose :cond holds for the bare ctx and the event params"
 (-> {:machine {:states {:A {:on {:GO [{:target :X :cond (fn [_ _] false)}
                                       {:target :Y :cond (fn [ctx params] (= [ctx params] [{:a 1} {:p 2}]))}
                                       {:target :Z}]}}}}
      :path [:A] :bare-ctx {:a 1} :event [:GO {:p 2}]}
     assoc-handler
     :handler
     :target)
 := :Y

 "options: one with no :cond always holds"
 (-> {:machine {:states {:A {:on {:GO [{:target :X :cond (fn [_ _] false)}
                                       {:target :Z}]}}}}
      :path [:A] :bare-ctx {} :event [:GO {}]}
     assoc-handler
     :handler)
 := {:target :Z})

(tests
 "an event handled nowhere: no handler, and a warning naming both paths"
 (with-redefs [warn (spy/spy)]
   (-> {:machine {:id :m :states {:A {}}}
        :path [:A] :bare-ctx {} :event [:GO {}]}
       assoc-handler
       :handler)
   := nil
   (spy/called-once-with? warn (str "Event :GO not found!. Event params {}\n. "
                                    "Paths: [:on :GO]\n or (:states :A :on :GO)\n don't exist in machine: :m"))
   := true))

(tests
 "options, none holding: no handler, and a warning printing the machine"
 ;; a def because identity matters: the warning prints this very machine, cond fns and all
 (def ^:private machine
   {:states {:A {:on {:GO [{:target :X :cond (fn [_ _] false)}]}}}})
 (with-redefs [warn (spy/spy)]
   (-> {:machine machine
        :path [:A] :bare-ctx {} :event [:GO {}]}
       assoc-handler
       :handler)
   := nil
   (spy/called-once-with? warn (str "No matching condition for the event :GO. Event params {}\n. Machine: "
                                    (prn-str machine)))
   := true))

;;; Tests — find-handler, for the event an invoke raised

(tests
 "the state's :invoke handler — not the machine's :on"
 (-> {:machine {:on {:on-done :X}
                :states {:B {:invoke {:src :s :on-done {:target :C}}}}}
      :path [:B] :bare-ctx {} :event [:on-done {:v 1}]}
     assoc-handler
     :handler)
 := {:target :C}

 "options: the first whose :cond holds for the bare ctx and the invoke's result"
 (-> {:machine {:states {:B {:invoke {:src :s
                                      :on-done [{:target :X :cond (fn [_ r] (= r {:v 2}))}
                                                {:target :Y :cond (fn [ctx r] (= [ctx r] [{:a 1} {:v 1}]))}]}}}}
      :path [:B] :bare-ctx {:a 1} :event [:on-done {:v 1}]}
     assoc-handler
     :handler
     :target)
 := :Y)

(tests
 "no handler for the outcome: none, and no warning"
 (with-redefs [warn (spy/spy)]
   (-> {:machine {:states {:B {:invoke {:src :s}}}}
        :path [:B] :bare-ctx {} :event [:on-error {}]}
       assoc-handler
       :handler)
   := nil
   (spy/not-called? warn) := true))

;;; Tests — run-action

(tests
 "the handler's action, through state/run-action, on the bare ctx with the event"
 ;; a def because identity matters: the spy is asserted with this very action
 (def ^:private action (fn [ctx _] ctx))
 (with-redefs [state/run-action (spy/stub {:count 2})]
   (-> {:opts {:o 1} :handler {:target :B :actions action} :bare-ctx {:a 1} :event [:GO {:p 1}]}
       assoc-action-result
       :new-ctx)
   := {:count 2}
   (spy/called-once-with? state/run-action {:o 1} action {:a 1} [:GO {:p 1}]) := true))

(tests
 "a bare target as handler: no action"
 (with-redefs [state/run-action (spy/stub {:a 1})]
   (-> {:opts {} :handler :B :bare-ctx {:a 1} :event [:GO {}]}
       assoc-action-result
       :new-ctx)
   := {:a 1}
   (spy/called-once-with? state/run-action {} nil {:a 1} [:GO {}]) := true))

;;; Tests — move-to-target

(tests
 "a {:target} handler: there, the new ctx kept, entered"
 (-> {:ctx {:_state :A :old 1} :opts {} :path [:A] :handler {:target :B} :new-ctx {:count 2}}
     move-to-target
     (select-keys [:ctx :entered]))
 := {:ctx {:_state :B :count 2}
     :entered :B}

 "a bare keyword handler in a nested state: a sibling, entered"
 (-> {:ctx {:_state [:C :C1]} :opts {} :path [:C :C1] :handler :C2 :new-ctx {}}
     move-to-target
     (select-keys [:ctx :entered]))
 := {:ctx {:_state [:C :C2]}
     :entered [:C :C2]}

 "a vector handler: an absolute path, under the :state-key given"
 (-> {:ctx {:state [:C :C1]} :opts {:state-key :state} :path [:C :C1] :handler [:B] :new-ctx {}}
     move-to-target
     (select-keys [:ctx :entered]))
 := {:ctx {:state :B}
     :entered :B}

 "a handler with no target: stays, the new ctx kept, nothing entered"
 (-> {:ctx {:_state :A :old 1} :opts {} :path [:A] :handler {:actions :f} :new-ctx {:count 2}}
     move-to-target
     (select-keys [:ctx :entered]))
 := {:ctx {:_state :A :count 2}
     :entered nil}

 "no handler: the ctx as it was, nothing entered"
 (-> {:ctx {:_state :A :old 1} :opts {} :path [:A] :handler nil :new-ctx {:old 1}}
     move-to-target
     (select-keys [:ctx :entered]))
 := {:ctx {:_state :A :old 1}
     :entered nil})

;;; Tests — step

(tests
 "threads the step map through the four stages, in order; the ctx and what it entered come out"
 (with-redefs [assoc-current-state  (spy/stub {:s 1})
               assoc-handler   (spy/stub {:s 2})
               assoc-action-result     (spy/stub {:s 3})
               move-to-target (spy/stub {:s 4 :ctx {:_state :B} :entered :B})]
   (step {:machine {} :ctx {:_state :A} :event [:GO {}] :opts {}})
   := {:ctx {:_state :B} :entered :B}
   (spy/called-once-with? assoc-current-state {:machine {} :ctx {:_state :A} :event [:GO {}] :opts {}})
   := true
   (spy/called-once-with? assoc-handler {:s 1}) := true
   (spy/called-once-with? assoc-action-result {:s 2}) := true
   (spy/called-once-with? move-to-target {:s 3}) := true))
