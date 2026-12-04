(ns taia.state-machines.flow-test
  "Integration tests: real machines through a running core.async flow, everything
  read from its one out channel. The last message for an id is :done? and holds
  what `transition` returns for the same machine, ctx and event; with :async?
  every microstep comes out before it."
  (:require
   [clojure.core.async :as async]
   [clojure.core.async.flow :as flow]
   [hyperfiddle.rcf :refer [tests]]
   [taia.state-machines.flow :refer [machine-flow]]
   [taia.state-machines.transition :refer [transition]]))

(defn- take!!
  "The next message on `ch`, or :timeout."
  [ch]
  (let [[v _] (async/alts!! [ch (async/timeout 5000)])]
    (if (nil? v) :timeout v)))

(defn- run-flow
  "Starts a flow for `machine`, injects `msgs` at [:machine :events], and returns
  every message out, in order, up to the :done? one of each msg."
  ([machine opts msgs] (run-flow machine opts msgs nil))
  ([machine opts msgs around-invoke]
   (let [out-ch (async/chan 100)
         f (flow/create-flow (machine-flow machine {:opts opts :out-ch out-ch :around-invoke around-invoke}))]
     (flow/start f)
     (flow/resume f)
     (try
       @(flow/inject f [:machine :events] msgs)
       (loop [out []
              left (count msgs)]
         (if (zero? left)
           out
           (let [m (take!! out-ch)]
             (cond
               (= :timeout m) (conj out m)
               (:done? m) (recur (conj out m) (dec left))
               :else (recur (conj out m) left)))))
       (finally
         (flow/stop f))))))

(defn- done
  "The settled {:id :ctx} of each :done? message."
  [out]
  (->> out (filter :done?) (map #(select-keys % [:id :ctx]))))

(def ^:private chained
  {:states
   {:a {:on {:START {:target :b}}}
    :b {:invoke {:src (fn [ctx] {:doubled (* 2 (:n ctx))})
                 :on-done {:target :c
                           :actions (fn [ctx result] (assoc ctx :doubled (:doubled result)))}}}
    :c {:invoke {:src (fn [ctx] {:plus-one (inc (:doubled ctx))})
                 :on-done {:target :su
                           :actions (fn [ctx result] (assoc ctx :plus-one (:plus-one result)))}}}
    :su {}}})

(tests
 "chained invokes, {:async? true}: every microstep out, in order, the last :done? with transition's ctx"
 (def ^:private out (run-flow chained {:async? true} [{:id 1 :ctx {:_state :a :n 3} :event [:START {}]}]))
 (map (juxt :event :entered :done?) out)
 := [[[:START {}] :b false]
     [[:on-done {:doubled 6}] :c false]
     [[:on-done {:plus-one 7}] :su true]]
 (map (comp :_state :ctx) out) := [:b :c :su]
 (done out) := [{:id 1 :ctx (transition chained {:_state :a :n 3} [:START {}])}]
 (done out) := [{:id 1 :ctx {:_state :su :n 3 :doubled 6 :plus-one 7}}])

(tests
 "chained invokes, not :async?: only the last step out"
 (def ^:private out (run-flow chained {} [{:id 1 :ctx {:_state :a :n 3} :event [:START {}]}]))
 out := [{:id 1
          :ctx {:_state :su :n 3 :doubled 6 :plus-one 7}
          :event [:on-done {:plus-one 7}]
          :entered :su
          :done? true}])

(def ^:private failing
  {:states
   {:a {:on {:START {:target :b}}}
    :b {:invoke {:src (fn [_] (throw (ex-info "Failed" {:reason :test})))
                 :on-error {:target :e
                            :actions (fn [ctx error] (assoc ctx :error error))}}}
    :e {}}})

(tests
 "an invoke that throws an ex-info: :on-error, as with transition"
 (def ^:private out (run-flow failing {} [{:id 1 :ctx {:_state :a} :event [:START {}]}]))
 (done out) := [{:id 1 :ctx (transition failing {:_state :a} [:START {}])}]
 (done out) := [{:id 1 :ctx {:_state :e :error {:reason :test}}}])

(tests
 "no invoke entered: one step, the last; the state under the :state-key given"
 (run-flow {:states {:a {:on {:GO :b}} :b {}}}
           {:state-key :st :async? true}
           [{:id :x :ctx {:st :a} :event [:GO {}]}])
 := [{:id :x :ctx {:st :b} :event [:GO {}] :entered :b :done? true}])

(tests
 "several ids at once, {:async? true}: each settles from its own ctx"
 (def ^:private out (run-flow chained {:async? true} (for [n (range 5)]
                                                       {:id n :ctx {:_state :a :n n} :event [:START {}]})))
 (sort-by :id (done out))
 := (for [n (range 5)]
      {:id n :ctx (transition chained {:_state :a :n n} [:START {}])})
 (count out) := 15)

(tests
 "the message's other keys ride along to every message out, through the invoke and back"
 (def ^:private reply (promise))
 (def ^:private out (run-flow chained {:async? true}
                              [{:id 1 :reply reply :trace {:t 1} :ctx {:_state :a :n 3} :event [:START {}]}]))
 (map (juxt :id :reply :trace) out)
 := [[1 reply {:t 1}] [1 reply {:t 1}] [1 reply {:t 1}]])

(tests
 ":around-invoke runs each :src with the message: here it binds what the :src reads"
 (def ^:private ^:dynamic *who* nil)
 (def ^:private whoami
   {:states {:a {:on {:START {:target :b}}}
             :b {:invoke {:src (fn [_] {:who *who*})
                          :on-done {:target :c :actions (fn [ctx r] (assoc ctx :who (:who r)))}}}
             :c {}}})
 (-> (run-flow whoami {} [{:user "ana" :ctx {:_state :a} :event [:START {}]}]
               (fn [msg run] (binding [*who* (:user msg)] (run))))
     first
     :ctx)
 := {:_state :c :who "ana"})

(tests
 "a :src that throws something other than an ex-info: the last message carries the :error"
 (def ^:private broken
   {:states {:a {:on {:START {:target :b}}}
             :b {:invoke {:src (fn [_] (throw (IllegalStateException. "down")))
                          :on-error :a}}}})
 (def ^:private out (run-flow broken {:async? true} [{:id 1 :ctx {:_state :a} :event [:START {}]}]))
 (map :done? out) := [false true]
 (-> out last :error ex-message) := "down"
 (-> out last :ctx) := {:_state :b}

 "an action that throws: the last message carries the :error, the ctx it stepped from"
 (def ^:private failing-action
   {:states {:a {:on {:GO {:target :b :actions (fn [_ _] (throw (ex-info "nope" {:k 1})))}}} :b {}}})
 (def ^:private out (run-flow failing-action {} [{:id 1 :ctx {:_state :a} :event [:GO {}]}]))
 (count out) := 1
 (-> out first :error ex-data) := {:k 1}
 (-> out first :ctx) := {:_state :a})
