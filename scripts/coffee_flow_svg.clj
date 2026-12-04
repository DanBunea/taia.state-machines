;; Generates the coffee machine animations (SMIL SVGs) in docs/img/:
;;
;;   coffee-actions.svg  REPL transitions through states, guards and actions
;;   coffee-invoke.svg   one transition, two steps: an invoke's outcome is an event
;;   coffee-flow.svg     the same BREW through a core.async flow, {:async? true}
;;
;;   bb flow-gif        ; writes the SVGs, then renders the GIFs
;;
;; The machine on the left, a REPL on the right, a caption strip below. Each
;; scene is a timeline of steps: REPL lines appear, an event flies to the
;; machine, the arrow it takes lights up, the current state and the ctx change.
;; Look and helpers follow taia.ds's scripts/component_flow_svg.clj (ramon.css
;; colours). The REPL results are checked by the coffee block in
;; test/taia/state_machines/transition_test.cljc — keep the two in sync.

(require '[clojure.string :as str])

;;; Palette (ramon.css) and fonts

(def PINK "#e92063")
(def BODY-BG "#f8f6f6")
(def CHROME "#0d1a15")
(def TEXT "#111827")
(def MUTED "#707683")
(def ACCENT-TEXT "#8a4a56")
(def ACCENT-BG "#fdeef0")
(def ACCENT-BORDER "#e8b4bc")
(def BOX-BORDER "#d9d2d5")
(def WIRE "#cfc6c9")
(def EVENT-C PINK)
(def INVOKE-C "#f59e0b")
(def ACTION-C "#7c3aed")
(def SANS "Poppins, system-ui, -apple-system, 'Segoe UI', sans-serif")
(def MONO "ui-monospace, SFMono-Regular, Menlo, Consolas, monospace")

(def W 1280)
(def H 720)

;;; The scene being drawn: its length and its steps (bound per scene)

(def ^:dynamic *T* 20.0)
(def ^:dynamic *steps* [])

;;; SVG helpers

(defn esc [s] (-> (str s) (str/replace "&" "&amp;") (str/replace "<" "&lt;") (str/replace ">" "&gt;")))
(defn fx [n] (format "%.4f" (double n)))
(defn kt [t] (fx (/ (max 0.0 (min *T* t)) *T*)))
(defn dur [] (str "dur=\"" *T* "s\" repeatCount=\"indefinite\""))

(defn anim-opacity
  "Opacity keyframes: `pts` is [[t v] …] (seconds, value), held flat before
   the first and after the last."
  [pts]
  (let [pts (concat [[0 (second (first pts))]] pts [[*T* (second (last pts))]])]
    (str "<animate attributeName=\"opacity\" values=\"" (str/join ";" (map (comp fx second) pts))
         "\" keyTimes=\"" (str/join ";" (map (comp kt first) pts)) "\" " (dur) "/>")))

(defn window
  "Visible (at `peak`) from t0 to t1, with short fades."
  ([t0 t1] (window t0 t1 1))
  ([t0 t1 peak]
   (let [f 0.25]
     (anim-opacity [[t0 0] [(+ t0 f) peak] [(- t1 f) peak] [t1 0]]))))

(defn motion
  "Moves the element along `path` between t0 and t1, at constant speed."
  [path t0 t1]
  (str "<animateMotion path=\"M " (str/join " L " (map #(str/join " " %) path))
       "\" keyPoints=\"0;0;1;1\" keyTimes=\"0;" (kt t0) ";" (kt t1) ";1\" calcMode=\"linear\" " (dur) "/>"))

(defn attrs [m] (str/join " " (for [[k v] m] (str (name k) "=\"" v "\""))))

(defn rect [{:keys [x y w h]} & {:as as}]
  (str "<rect x=\"" x "\" y=\"" y "\" width=\"" w "\" height=\"" h "\" " (attrs as) "/>"))

(defn text [x y s & {:as as}]
  (str "<text x=\"" x "\" y=\"" y "\" " (attrs as) ">" s "</text>"))

(defn grow [{:keys [x y w h]} d] {:x (- x d) :y (- y d) :w (+ w (* 2 d)) :h (+ h (* 2 d))})

(defn appear
  "`content`, hidden until t."
  [t content]
  (str "<g opacity=\"0\">" (anim-opacity [[t 0] [(+ t 0.15) 1]]) content "</g>"))

(defn phases
  "One value per phase: `timeline` is [[t content] …], each shown from its t
   until the next one's (the first from 0, the last until the end)."
  [timeline]
  (str/join
   (for [[[t0 content] [t1 _]] (partition 2 1 (concat timeline [[nil nil]]))]
     (str "<g opacity=\"" (if (zero? t0) 1 0) "\">"
          (anim-opacity (cond-> (if (zero? t0) [[0 1]] [[t0 0] [(+ t0 0.01) 1]])
                          t1 (conj [t1 1] [(+ t1 0.01) 0])))
          content "</g>"))))

(defn code-line
  "A mono line from [[text colour] …] segments (a bare string is plain text)."
  ([x y segs] (code-line x y segs {}))
  ([x y segs {:keys [size fill] :or {size 14 fill TEXT}}]
   (str "<text x=\"" x "\" y=\"" y "\" font-family=\"" MONO "\" font-size=\"" size "\" fill=\"" fill "\" xml:space=\"preserve\">"
        (str/join (for [s segs]
                    (if (string? s)
                      (esc s)
                      (str "<tspan fill=\"" (second s) "\">" (esc (first s)) "</tspan>"))))
        "</text>")))

(defn glows
  "One pink outline per target ({key [box rx]}); it pulses during every step
   whose :glow names it."
  [targets]
  (str/join
   (for [[k [b rx]] targets
         :let [ws (for [{[t0 t1] :t g :glow} *steps* :when (some #{k} g)] [t0 t1])]
         :when (seq ws)]
     (str "<rect " (attrs (let [{:keys [x y w h]} (grow b 8)] {:x x :y y :width w :height h}))
          " rx=\"" (+ rx 6) "\" fill=\"none\" stroke=\"" PINK "\" stroke-width=\"4\" opacity=\"0\">"
          (anim-opacity
           (concat [[0 0]]
                   (mapcat (fn [[t0 t1]]
                             (concat [[t0 0]]
                                     (for [t (range (+ t0 0.2) (- t1 0.2) 0.25)]
                                       [t (+ 0.3 (* 0.4 (Math/pow (Math/sin (* 2.2 (- t t0))) 2)))])
                                     [[(- t1 0.01) 0]]))
                           ws)))
          "</rect>"))))

(defn packet [{:keys [path move label color]}]
  (let [[t0 t1] move
        w (+ 28 (* 8.1 (count label)))]
    (str "<g opacity=\"0\">"
         (anim-opacity [[(- t0 0.2) 0] [t0 1] [(+ t1 0.25) 1] [(+ t1 0.5) 0]])
         (motion path t0 t1)
         "<rect x=\"" (- (/ w 2)) "\" y=\"-16\" width=\"" w "\" height=\"32\" rx=\"16\" fill=\"" color "\"/>"
         (text 0 5 (esc label) :text-anchor "middle" :font-size 13 :font-weight 600 :font-family MONO :fill "#ffffff")
         "</g>")))

(defn caption [i {[t0 t1] :t :keys [title] lines :text}]
  (str "<g opacity=\"0\">" (window t0 t1)
       "<circle cx=\"66\" cy=\"636\" r=\"15\" fill=\"" PINK "\"/>"
       (text 66 641 (inc i) :text-anchor "middle" :font-size 14 :font-weight 700 :fill "#ffffff")
       (text 94 642 (esc title) :font-size 20 :font-weight 600 :fill TEXT)
       (str/join (map-indexed (fn [j l] (text 94 (+ 668 (* 21 j)) (esc l) :font-size 15 :fill MUTED)) lines))
       "</g>"))

;;; The machine: four states, seven arrows

(def machine-box {:x 32 :y 96 :w 744 :h 494})
(def repl-box {:x 800 :y 96 :w 448 :h 494})
(def ctx-box {:x 52 :y 500 :w 704 :h 70})

(def states
  {:idle    {:x 80  :y 190 :w 160 :h 64}
   :ready   {:x 470 :y 190 :w 160 :h 64}
   :brewing {:x 470 :y 400 :w 160 :h 72}
   :served  {:x 80  :y 400 :w 160 :h 72}})

(def invoke-badge {:x 490 :y 438 :w 120 :h 24})

(defn center-x [k] (let [{:keys [x w]} (states k)] (+ x (/ w 2))))

(def arrows
  ;; key → {:path :label [x y anchor] :event :guard :action}
  {:coin-stay  {:path [[130 190] [130 158] [190 158] [190 186]]
                :label [160 148 "middle"] :event "COIN" :action "add-coin"}
   :coin-ready {:path [[240 210] [466 210]]
                :label [353 200 "middle"] :event "COIN" :guard "enough?" :action "add-coin"}
   :cancel     {:path [[470 236] [244 236]]
                :label [357 258 "middle"] :event "CANCEL" :action "refund"}
   :brew       {:path [[590 254] [590 396]]
                :label [602 330 "start"] :event "BREW"}
   :on-error   {:path [[510 400] [510 258]]
                :label [498 330 "end"] :event "on-error" :action "keep-error"}
   :on-done    {:path [[470 436] [244 436]]
                :label [357 426 "middle"] :event "on-done" :action "keep-cup"}
   :take       {:path [[160 400] [160 258]]
                :label [172 330 "start"] :event "TAKE" :action "clear"}})

(defn arrow-label [{[x y anchor] :label :keys [event guard action]} lit?]
  (str "<text x=\"" x "\" y=\"" y "\" text-anchor=\"" anchor "\" font-family=\"" MONO "\" font-size=\"13\""
       (when lit? " font-weight=\"700\"") ">"
       "<tspan fill=\"" (if lit? PINK ACCENT-TEXT) "\">" (esc event) "</tspan>"
       (when guard (str "<tspan fill=\"" MUTED "\"> [" (esc guard) "]</tspan>"))
       (when action (str "<tspan fill=\"" MUTED "\"> / </tspan><tspan fill=\"" ACTION-C "\">" (esc action) "</tspan>"))
       "</text>"))

(defn arrow-path [pts color width marker]
  (str "<polyline points=\"" (str/join " " (map #(str/join "," %) pts)) "\" fill=\"none\" stroke=\"" color
       "\" stroke-width=\"" width "\" stroke-linejoin=\"round\" marker-end=\"url(#" marker ")\"/>"))

(defn draw-arrows
  "Every arrow in grey; each also in pink, shown during the [t0 t1] windows
   the steps' :arrows give it."
  []
  (str/join
   (for [[k a] arrows
         :let [ws (for [{lit :arrows} *steps* [k' t0 t1] lit :when (= k k')] [t0 t1])]]
     (str (arrow-path (:path a) WIRE 2.5 "arrow")
          (arrow-label a false)
          (when (seq ws)
            (str "<g opacity=\"0\">"
                 (anim-opacity (concat [[0 0]] (mapcat (fn [[t0 t1]] [[t0 0] [(+ t0 0.2) 1] [(- t1 0.3) 1] [t1 0]]) ws)))
                 (arrow-path (:path a) PINK 4 "arrow-lit")
                 (rect (let [[x y anchor] (:label a)
                             w (* 7.9 (+ (count (:event a))
                                         (if (:guard a) (+ 3 (count (:guard a))) 0)
                                         (if (:action a) (+ 3 (count (:action a))) 0)))
                             x0 (case anchor "middle" (- x (/ w 2)) "end" (- x w) x)]
                         {:x (- x0 6) :y (- y 15) :w (+ w 12) :h 21})
                       :rx 6 :fill "#ffffff")
                 (arrow-label a true)
                 "</g>"))))))

(defn state-box [k b current-windows]
  (str (rect b :rx 14 :fill "#ffffff" :stroke BOX-BORDER :stroke-width 1.5)
       ;; current: filled, pink border
       (when (seq current-windows)
         (str "<g opacity=\"0\">"
              (anim-opacity (concat [[0 0]] (mapcat (fn [[t0 t1]] [[t0 0] [(+ t0 0.2) 1] [(- t1 0.2) 1] [t1 0]]) current-windows)))
              (rect b :rx 14 :fill ACCENT-BG :stroke PINK :stroke-width 3)
              "</g>"))
       (text (+ (:x b) (/ (:w b) 2)) (+ (:y b) (if (= k :brewing) 28 39)) (esc (str k))
             :text-anchor "middle" :font-size 19 :font-weight 600 :font-family MONO :fill TEXT)))

(defn current-windows
  "{state [[t0 t1] …]} from a [[t state] …] timeline."
  [timeline]
  (reduce (fn [m [[t0 s] [t1 _]]] (update m s (fnil conj []) [t0 (or t1 (+ *T* 1))]))
          {}
          (partition 2 1 (concat timeline [[nil nil]]))))

(defn machine-panel [{:keys [state-timeline ctx-timeline]}]
  (let [cw (current-windows state-timeline)]
    (str
     (rect machine-box :rx 16 :fill "#ffffff" :fill-opacity "0.55" :stroke BOX-BORDER :stroke-width 1.5)
     (text 52 130 "machine" :font-size 13 :font-weight 600 :fill MUTED :letter-spacing "0.08em")
     (text 756 130 ":coffee" :font-size 13 :font-family MONO :fill MUTED :text-anchor "end")
     (draw-arrows)
     (str/join (for [[k b] states] (state-box k b (cw k))))
     ;; the invoke, inside :brewing
     (rect invoke-badge :rx 12 :fill "#fff7ed" :stroke "#fdba74" :stroke-width 1.2)
     (code-line 503 455 [["invoke " MUTED] ["brew!" INVOKE-C]] {:size 13})
     ;; the ctx
     (rect ctx-box :rx 12 :fill "#ffffff" :stroke ACCENT-BORDER :stroke-width 1.5)
     (text 72 530 "CTX" :font-size 12 :font-weight 600 :fill MUTED :letter-spacing "0.08em")
     (phases (for [[t s] ctx-timeline] [t (code-line 72 556 [[s ACCENT-TEXT]] {:size 16})])))))

;;; The REPL: the action functions on top (you write them), then the calls

(def repl-x (+ (:x repl-box) 18))
(def c-code "#e5e7eb")
(def c-comment "#7d8b85")
(def c-result "#f9a8d4")
(def c-trace "#fcd34d")

(def ^:dynamic *repl*
  "The scene's REPL: :y0 (first baseline), :lh (line height), :size (font),
   :fns {fn-key [first-line n-lines]} (where each function's code is)."
  {})

(defn ly [i] (+ (:y0 *repl*) (* (:lh *repl*) i)))

(defn windows
  "The [t0 t1] windows the steps' `field` gives `k` ([[k t0 t1] …] per step)."
  [field k]
  (for [step *steps* [k' t0 t1] (field step) :when (= k k')] [t0 t1]))

(defn fn-highlight
  "A pink band behind a function's code, shown while it runs."
  [k [i n]]
  (let [ws (windows :runs k)
        {:keys [lh size]} *repl*]
    (when (seq ws)
      (str "<g opacity=\"0\">"
           (anim-opacity (concat [[0 0]] (mapcat (fn [[t0 t1]] [[t0 0] [(+ t0 0.2) 1] [(- t1 0.2) 1] [t1 0]]) ws)))
           (rect {:x (- repl-x 8) :y (- (ly i) size 1) :w 428 :h (+ (* n lh) 4)}
                 :rx 6 :fill PINK :fill-opacity "0.22" :stroke PINK :stroke-width 1.5)
           "</g>"))))

(defn repl-panel [lines]
  (str
   (rect repl-box :rx 16 :fill CHROME :stroke CHROME :stroke-width 1.5)
   (text 818 130 "REPL" :font-size 13 :font-weight 600 :fill "#9ca3af" :letter-spacing "0.08em")
   (text 1230 130 (:ns *repl* "taia.state-machines.core") :font-size 11 :fill c-comment :text-anchor "end" :font-family MONO)
   (str/join (for [[k at] (:fns *repl*)] (fn-highlight k at)))
   (str/join
    (for [{:keys [i at s kind]} lines]
      (appear at (code-line repl-x (ly i) [s] {:size (:size *repl*)
                                               :fill (case kind :result c-result :trace c-trace c-code)}))))))

(defn code
  "Lines from `i` on, all there from the start: the functions you write."
  [i & ss]
  (map-indexed (fn [j s] {:i (+ i j) :at 0 :s s}) ss))

(defn from-repl
  "A packet's path from REPL line `i` to the top of state `k`."
  [i k]
  (let [y (- (ly i) 5)]
    [[800 y] [786 y] [786 118] [(center-x k) 118] [(center-x k) 184]]))

(defn to-ctx
  "A packet's path from function `k`'s code in the REPL to the ctx card: the
   action returns the new ctx."
  [k]
  (let [y (- (ly (first (get-in *repl* [:fns k]))) 5)]
    [[800 y] [712 y] [712 535] [620 535]]))

(defn action-packet [k t0 t1]
  {:path (to-ctx k) :move [t0 t1] :label (str (name k) " → ctx") :color ACTION-C})

;;; Page

(defn page [{:keys [title subtitle generated]} body glow-targets]
  (str
   "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " W " " H "\" width=\"" W "\" height=\"" H "\" font-family=\"" SANS "\">\n"
   "<!-- GENERATED by scripts/coffee_flow_svg.clj — edit that, not this file. " generated
   ", " *T* " s loop. `bb flow-gif` renders the GIF. -->\n"
   "<defs>"
   "<marker id=\"arrow\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"7\" markerHeight=\"7\" orient=\"auto-start-reverse\">"
   "<path d=\"M 0 0 L 10 5 L 0 10 z\" fill=\"" WIRE "\"/></marker>"
   "<marker id=\"arrow-lit\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"5\" markerHeight=\"5\" orient=\"auto-start-reverse\">"
   "<path d=\"M 0 0 L 10 5 L 0 10 z\" fill=\"" PINK "\"/></marker>"
   "</defs>\n"
   (rect {:x 0 :y 0 :w W :h H} :fill BODY-BG)
   (text 32 46 (esc title) :font-size 24 :font-weight 600 :fill TEXT)
   (text 32 72 (esc subtitle) :font-size 14 :fill MUTED)
   body
   (glows glow-targets)
   (str/join (map packet (mapcat :packets *steps*)))
   (rect {:x 32 :y 606 :w 1216 :h 98} :rx 16 :fill "#ffffff" :stroke ACCENT-BORDER :stroke-width 1.5)
   (str/join (map-indexed caption *steps*))
   "\n</svg>\n"))

(def glow-targets
  {:machine [machine-box 16]
   :repl    [repl-box 16]
   :ctx     [ctx-box 12]
   :brewing [(states :brewing) 14]
   :invoke  [invoke-badge 12]})

;;; ---------------------------------------------------------------------------
;;; Scene 1 — states, guards and actions
;;; ---------------------------------------------------------------------------

(def actions-repl
  {:y0 160 :lh 19 :size 13
   :fns {:enough? [0 2] :add-coin [2 2] :refund [4 2]}})

(defn actions-steps []
  [{:t [0.0 4.5]
    :glow [:machine]
    :runs [[:enough? 0.3 4.3] [:add-coin 0.3 4.3] [:refund 0.3 4.3]]
    :title "You write the machine and its functions"
    :text ["The machine is a map: states, and per event a [guard] and / action. Guards and actions"
           "are plain functions of the ctx and the event's params; an action returns the new ctx."]}
   {:t [4.5 10.5]
    :packets [{:path (from-repl 7 :idle) :move [5.4 6.6] :label "[:COIN {:value 1}]" :color EVENT-C}
              (action-packet :add-coin 8.2 9.0)]
    :runs [[:enough? 6.8 8.0] [:add-coin 8.0 9.6]]
    :arrows [[:coin-stay 8.0 10.5]]
    :title "A coin, not enough yet: add-coin, and it stays"
    :text ["COIN has two options. The first's guard, enough?, is false (0 + 1 < 2), so the second is taken:"
           "add-coin, no target. The action is what changes the ctx: :credit 0 → 1."]}
   {:t [10.5 16.0]
    :packets [{:path (from-repl 13 :idle) :move [11.2 12.4] :label "[:COIN {:value 1}]" :color EVENT-C}
              (action-packet :add-coin 14.0 14.8)]
    :runs [[:enough? 12.6 13.8] [:add-coin 13.8 15.4]]
    :arrows [[:coin-ready 13.8 16.0]]
    :title "Another coin: enough? is true — add-coin, then :ready"
    :text ["Now 1 + 1 ≥ 2, so the first option wins: its action runs, then the state moves to its target."
           "*1 is the last result: the ctx goes back in exactly as it came out."]}
   {:t [16.0 21.0]
    :packets [{:path (from-repl 18 :ready) :move [16.7 17.9] :label "[:CANCEL {}]" :color EVENT-C}
              (action-packet :refund 18.3 19.1)]
    :runs [[:refund 18.1 19.7]]
    :arrows [[:cancel 18.1 21.0]]
    :title "CANCEL: refund, then :idle"
    :text ["refund returns the ctx with :credit 0, and the target puts the state back to :idle."]}
   {:t [21.0 25.5]
    :glow [:repl :ctx]
    :title "Data in, data out"
    :text ["transition is a function: no machine instance, nothing kept between calls."
           "Where the ctx lives between events (signals, a db row, an atom) is up to you."]}])

(defn actions-scene []
  (page
   {:title "taia.state-machines — states, guards and actions"
    :subtitle "(transition machine ctx [event params]) → the new ctx"
    :generated "The coffee machine: COIN, COIN, CANCEL from the REPL"}
   (str
    (machine-panel {:state-timeline [[0 :idle] [14.8 :ready] [19.1 :idle]]
                    :ctx-timeline [[0 "{:_state :idle :credit 0}"]
                                   [9.0 "{:_state :idle :credit 1}"]
                                   [14.8 "{:_state :ready :credit 2}"]
                                   [19.1 "{:_state :idle :credit 0}"]]})
    (repl-panel (concat
                 (code 0
                       "(defn enough? [ctx {:keys [value]}]"
                       "  (>= (+ (:credit ctx) value) 2))"
                       "(defn add-coin [ctx {:keys [value]}]"
                       "  (update ctx :credit + value))"
                       "(defn refund [ctx _]"
                       "  (assoc ctx :credit 0))")
                 [{:i 7 :at 4.7 :s "(transition machine"}
                  {:i 8 :at 4.9 :s "  {:_state :idle :credit 0} [:COIN {:value 1}])"}
                  {:i 9 :at 7.0 :s ";; enough?  0 + 1 >= 2 → false" :kind :trace}
                  {:i 10 :at 8.2 :s ";; add-coin :credit 0 → 1" :kind :trace}
                  {:i 11 :at 9.2 :s ";; => {:_state :idle :credit 1}" :kind :result}
                  {:i 13 :at 10.7 :s "(transition machine *1 [:COIN {:value 1}])"}
                  {:i 14 :at 12.8 :s ";; enough?  1 + 1 >= 2 → true" :kind :trace}
                  {:i 15 :at 14.0 :s ";; add-coin :credit 1 → 2, then :ready" :kind :trace}
                  {:i 16 :at 15.0 :s ";; => {:_state :ready :credit 2}" :kind :result}
                  {:i 18 :at 16.2 :s "(transition machine *1 [:CANCEL {}])"}
                  {:i 19 :at 18.3 :s ";; refund   :credit 2 → 0, then :idle" :kind :trace}
                  {:i 20 :at 19.3 :s ";; => {:_state :idle :credit 0}" :kind :result}])))
   glow-targets))

;;; ---------------------------------------------------------------------------
;;; Scene 2 — an invoke: one call, two steps
;;; ---------------------------------------------------------------------------

(def invoke-repl
  {:y0 160 :lh 17 :size 12
   :fns {:brew! [0 4] :keep-cup [4 3] :keep-error [7 2]}})

(defn invoke-steps []
  [{:t [0.0 4.5]
    :glow [:brewing :invoke]
    :runs [[:brew! 0.3 4.3]]
    :title "An invoke: a state that does something when it is entered"
    :text [":brewing has an :invoke — its :src, brew!, runs as soon as a transition enters the state."
           "What it returns, or throws, becomes one more event for that state."]}
   {:t [4.5 9.0]
    :packets [{:path (from-repl 10 :ready) :move [5.5 6.7] :label "[:BREW {}]" :color EVENT-C}]
    :arrows [[:brew 6.7 9.0]]
    :title "Step 1: BREW → :brewing"
    :text ["An ordinary step: the handler for BREW, no action, target :brewing."
           "But the step entered a state with an :invoke, so transition does not return yet."]}
   {:t [9.0 13.0]
    :glow [:invoke]
    :runs [[:brew! 9.4 12.6]]
    :packets [{:path [[550 396] [550 366]] :move [10.6 11.8] :label "[:on-done {:cup :espresso}]" :color INVOKE-C}]
    :title "brew! runs: its result is an event"
    :text ["transition runs :src on the ctx (the one side effect) and turns the result into [:on-done result]."
           "Had it thrown an ex-info, the event would be [:on-error ex-data]."]}
   {:t [13.0 18.0]
    :runs [[:keep-cup 13.4 15.6]]
    :packets [(action-packet :keep-cup 14.0 14.8)]
    :arrows [[:on-done 13.2 18.0]]
    :title "Step 2: :on-done → :served, keep-cup"
    :text ["The event is handled like any other, from the invoke's :on-done: keep-cup returns the new ctx,"
           "then :served. :served has no invoke, so transition returns. One call, two steps."]}
   {:t [18.0 22.5]
    :packets [{:path (from-repl 18 :ready) :move [19.0 20.2] :label "[:BREW {}]" :color EVENT-C}]
    :arrows [[:brew 20.2 22.5]]
    :title "Out of water: the same call, the same first step"
    :text ["A ctx with :water 0. BREW → :brewing, and the invoke runs again."]}
   {:t [22.5 27.5]
    :glow [:invoke]
    :runs [[:brew! 22.7 24.4] [:keep-error 24.6 26.6]]
    :packets [{:path [[550 396] [550 366]] :move [23.0 24.0] :label "[:on-error {:reason :no-water}]" :color INVOKE-C}
              (action-packet :keep-error 25.2 26.0)]
    :arrows [[:on-error 24.4 27.5]]
    :title "brew! throws: :on-error → :ready, keep-error"
    :text ["The ex-info's data is the event's params: keep-error stores the reason, the machine is back in :ready."
           "The credit is untouched: nothing was served."]}
   {:t [27.5 31.5]
    :glow [:repl]
    :title "One call, as many steps as it takes"
    :text ["transition steps, and while the state a step entered has an :invoke, runs it and steps again."
           "Every step is pure; running :src is the only side effect, and it happens in one place."]}])

(defn invoke-scene []
  (page
   {:title "taia.state-machines — an invoke is one more event"
    :subtitle "entering a state with an :invoke runs its :src; the outcome is the next step's event"
    :generated "The coffee machine: BREW, then BREW with no water, from the REPL"}
   (str
    (machine-panel {:state-timeline [[0 :ready] [7.3 :brewing] [14.8 :served] [18.5 :ready] [20.8 :brewing] [26.0 :ready]]
                    :ctx-timeline [[0 "{:_state :ready :credit 2 :water 3}"]
                                   [7.3 "{:_state :brewing :credit 2 :water 3}"]
                                   [14.8 "{:_state :served :credit 0 :water 2 :cup :espresso}"]
                                   [18.5 "{:_state :ready :credit 2 :water 0}"]
                                   [20.8 "{:_state :brewing :credit 2 :water 0}"]
                                   [26.0 "{:_state :ready :credit 2 :water 0 :error :no-water}"]]})
    (repl-panel (concat
                 (code 0
                       "(defn brew! [{:keys [water]}]"
                       "  (when (zero? water)"
                       "    (throw (ex-info \"out of water\" {:reason :no-water})))"
                       "  {:cup :espresso})"
                       "(defn keep-cup [ctx {:keys [cup]}]"
                       "  (-> ctx (assoc :cup cup :credit 0)"
                       "          (update :water dec)))"
                       "(defn keep-error [ctx {:keys [reason]}]"
                       "  (assoc ctx :error reason))")
                 [{:i 10 :at 4.7 :s "(transition machine"}
                  {:i 11 :at 4.9 :s "  {:_state :ready :credit 2 :water 3} [:BREW {}])"}
                  {:i 12 :at 7.4 :s ";; step 1  :ready → :brewing" :kind :trace}
                  {:i 13 :at 11.0 :s ";; brew!   → [:on-done {:cup :espresso}]" :kind :trace}
                  {:i 14 :at 13.6 :s ";; step 2  keep-cup, :brewing → :served" :kind :trace}
                  {:i 15 :at 15.6 :s ";; => {:_state :served :credit 0" :kind :result}
                  {:i 16 :at 15.6 :s ";;     :water 2 :cup :espresso}" :kind :result}
                  {:i 18 :at 18.2 :s "(transition machine"}
                  {:i 19 :at 18.4 :s "  {:_state :ready :credit 2 :water 0} [:BREW {}])"}
                  {:i 20 :at 20.9 :s ";; step 1  :ready → :brewing" :kind :trace}
                  {:i 21 :at 23.4 :s ";; brew!   throws → [:on-error {:reason :no-water}]" :kind :trace}
                  {:i 22 :at 24.6 :s ";; step 2  keep-error, :brewing → :ready" :kind :trace}
                  {:i 23 :at 26.6 :s ";; => {:_state :ready :credit 2 :water 0" :kind :result}
                  {:i 24 :at 26.6 :s ";;     :error :no-water}" :kind :result}])))
   glow-targets))

;;; ---------------------------------------------------------------------------
;;; Scene 3 — the same BREW through a core.async flow, {:async? true}
;;; ---------------------------------------------------------------------------

(def OUT-C "#0f766e")

(def flow-box {:x 32 :y 96 :w 744 :h 494})
(def mproc-box {:x 72 :y 160 :w 320 :h 172})
(def iproc-box {:x 72 :y 410 :w 320 :h 156})
(def out-box {:x 468 :y 160 :w 288 :h 406})
(def brew-badge {:x 92 :y 494 :w 280 :h 50})
(def bar {:x 166 :y 513 :w 190 :h 12})
(def card-1 {:x 484 :y 226 :w 256 :h 84})
(def card-2 {:x 484 :y 330 :w 256 :h 102})

(def chips
  {:ready   {:x 88  :y 262 :w 92 :h 40}
   :brewing {:x 188 :y 262 :w 92 :h 40}
   :served  {:x 288 :y 262 :w 92 :h 40}})

(def wires
  ;; key → {:path :label [x y anchor text]}
  {:events     {:path [[232 112] [232 156]] :label [244 142 "start" ":events"]}
   :to-invoke  {:path [[172 332] [172 406]] :label [162 374 "end" ":to-invoke"]}
   :to-machine {:path [[292 410] [292 336]] :label [302 374 "start" ":to-machine"]}
   :out        {:path [[392 236] [480 236]] :label [436 226 "middle" ":out"]}})

(defn draw-wires
  "Every wire in grey; in pink during the [t0 t1] windows the steps' :arrows give it."
  []
  (str/join
   (for [[k {:keys [path] [x y anchor label] :label}] wires
         :let [ws (windows :arrows k)
               lbl (fn [c w] (text x y (esc label) :text-anchor anchor :font-size 13 :font-family MONO
                                   :fill c :font-weight w))]]
     (str (arrow-path path WIRE 2.5 "arrow")
          (lbl ACCENT-TEXT 400)
          (when (seq ws)
            (str "<g opacity=\"0\">"
                 (anim-opacity (concat [[0 0]] (mapcat (fn [[t0 t1]] [[t0 0] [(+ t0 0.2) 1] [(- t1 0.3) 1] [t1 0]]) ws)))
                 (arrow-path path PINK 4 "arrow-lit")
                 (lbl PINK 700)
                 "</g>"))))))

(defn chip [k b windows]
  (str (rect b :rx 10 :fill "#ffffff" :stroke BOX-BORDER :stroke-width 1.2)
       (when (seq windows)
         (str "<g opacity=\"0\">"
              (anim-opacity (concat [[0 0]] (mapcat (fn [[t0 t1]] [[t0 0] [(+ t0 0.2) 1] [(- t1 0.2) 1] [t1 0]]) windows)))
              (rect b :rx 10 :fill ACCENT-BG :stroke PINK :stroke-width 2.5)
              "</g>"))
       (text (+ (:x b) (/ (:w b) 2)) (+ (:y b) 26) (esc (str k))
             :text-anchor "middle" :font-size 14 :font-weight 600 :font-family MONO :fill TEXT)))

(defn out-card [b at lines done?]
  (appear at
          (str (rect b :rx 10 :fill (if done? ACCENT-BG "#ffffff") :stroke (if done? PINK OUT-C) :stroke-width 2)
               (str/join (map-indexed (fn [j l] (code-line (+ (:x b) 14) (+ (:y b) 24 (* 18 j)) [l] {:size 12}))
                                      lines)))))

(defn flow-panel [{:keys [state-timeline brew-run]}]
  (let [cw (current-windows state-timeline)
        [r0 r1] brew-run]
    (str
     (rect flow-box :rx 16 :fill "#ffffff" :fill-opacity "0.55" :stroke BOX-BORDER :stroke-width 1.5)
     (text 52 136 "flow" :font-size 13 :font-weight 600 :fill MUTED :letter-spacing "0.08em")
     (text 756 136 "(machine-flow coffee {:opts {:async? true}})" :font-size 12 :font-family MONO :fill MUTED :text-anchor "end")
     ;; the :machine proc
     (rect mproc-box :rx 14 :fill "#ffffff" :stroke BOX-BORDER :stroke-width 1.5)
     (text 92 194 ":machine" :font-size 18 :font-weight 700 :font-family MONO :fill TEXT)
     (text 92 220 "step/step — one step, pure" :font-size 13 :fill MUTED)
     (str/join (for [[k b] chips] (chip k b (cw k))))
     ;; the :invoke proc
     (rect iproc-box :rx 14 :fill "#ffffff" :stroke BOX-BORDER :stroke-width 1.5)
     (text 92 444 ":invoke" :font-size 18 :font-weight 700 :font-family MONO :fill TEXT)
     (text 92 470 "invoke-event — runs the :src" :font-size 13 :fill MUTED)
     (rect brew-badge :rx 12 :fill "#fff7ed" :stroke "#fdba74" :stroke-width 1.2)
     (code-line 106 524 [["brew!" INVOKE-C]] {:size 14})
     (rect bar :rx 6 :fill "#ffedd5")
     (str "<rect x=\"" (:x bar) "\" y=\"" (:y bar) "\" width=\"0\" height=\"" (:h bar) "\" rx=\"6\" fill=\"" INVOKE-C "\">"
          "<animate attributeName=\"width\" values=\"0;0;" (:w bar) ";" (:w bar) ";0;0\" keyTimes=\"0;"
          (kt r0) ";" (kt r1) ";" (kt (+ r1 1.4)) ";" (kt (+ r1 1.41)) ";1\" " (dur) "/></rect>")
     (str "<g opacity=\"0\">" (window r0 r1)
          (text (+ (:x bar) (:w bar)) (- (:y bar) 6) "running…" :font-size 11 :fill INVOKE-C :text-anchor "end")
          "</g>")
     ;; the out channel
     (rect out-box :rx 14 :fill "#ffffff" :stroke OUT-C :stroke-width 1.5)
     (text 484 194 "out-ch" :font-size 16 :font-weight 700 :font-family MONO :fill OUT-C)
     (text 484 214 "every step; the last one :done? true" :font-size 12 :fill MUTED)
     (draw-wires))))

(def flow-glow-targets
  {:mproc [mproc-box 14]
   :iproc [iproc-box 14]
   :out   [out-box 14]
   :repl  [repl-box 16]})

(def flow-repl
  {:y0 160 :lh 17 :size 12 :fns {} :ns "taia.state-machines.flow"})

(defn flow-steps []
  [{:t [0.0 4.5]
    :glow [:mproc :iproc]
    :title "transition's loop, as two procs in a cycle"
    :text [":machine runs one step at a time (pure); entering a state with an :invoke sends it to :invoke,"
           "which runs the :src and sends the event it raised back. One channel in, one out."]}
   {:t [4.5 8.0]
    :packets [{:path [[800 (- (ly 7) 5)] [786 (- (ly 7) 5)] [786 112] [232 112] [232 156]]
               :move [5.2 6.6] :label "[:BREW {}]" :color EVENT-C}]
    :arrows [[:events 5.6 7.4]]
    :title "Step 1: BREW → :brewing"
    :text ["The event goes in at [:machine :events], with the ctx it steps from. An ordinary step:"
           "BREW, target :brewing — a state with an :invoke."]}
   {:t [8.0 13.5]
    :packets [{:path [[172 332] [172 406]] :move [8.2 9.2] :label "brew!" :color INVOKE-C}
              {:path [[392 236] [612 236] [612 266]] :move [8.2 9.2] :label ":brewing" :color OUT-C}]
    :arrows [[:to-invoke 8.2 9.8] [:out 8.2 9.8]]
    :title "{:async? true}: the step comes out at once, while brew! runs"
    :text ["The invoke goes to :invoke, and the step to the out channel: :done? false. The caller sees :brewing"
           "while the coffee is still being made — transition alone returns only when it is done."]}
   {:t [13.5 17.5]
    :glow [:iproc]
    :packets [{:path [[292 410] [292 336]] :move [15.0 16.2] :label "[:on-done {:cup :espresso}]" :color INVOKE-C}]
    :arrows [[:to-machine 15.0 16.8]]
    :title "brew! returns: [:on-done …] goes back to :machine"
    :text ["invoke-event turns the result into the next event ([:on-error ex-data] had it thrown)"
           "and sends it, with the ctx, back to the machine at :from-invoke."]}
   {:t [17.5 23.0]
    :packets [{:path [[392 236] [612 236] [612 376]] :move [18.0 19.2] :label ":served" :color OUT-C}]
    :arrows [[:out 18.0 19.8]]
    :title "Step 2: keep-cup, → :served — the last, :done? true"
    :text [":served has no invoke, so this step is the last: :done? true, and its ctx is what transition"
           "returns. Send the next event for this :id only after it."]}
   {:t [23.0 28.0]
    :glow [:out :repl]
    :title "One channel out: every step, the last :done?"
    :text ["Without :async?, only the :done? message comes out. Either way the ctx travels in the messages,"
           "so one flow runs any number of machines, told apart by :id."]}])

(defn flow-scene []
  (page
   {:title "taia.state-machines — transition as a core.async flow"
    :subtitle "with {:async? true} every step comes out as it happens; the last one is :done? true"
    :generated "The coffee machine: BREW through machine-flow, {:async? true}"}
   (str
    (flow-panel {:state-timeline [[0 :ready] [6.8 :brewing] [17.6 :served]]
                 :brew-run [9.4 15.0]})
    (out-card card-1 9.2 ["{:id 1 :done? false"
                          " :entered :brewing"
                          " :ctx {:_state :brewing …}}"] false)
    (out-card card-2 19.2 ["{:id 1 :done? true"
                           " :entered :served"
                           " :ctx {:_state :served"
                           "       :cup :espresso …}}"] true)
    (appear 23.4 (text 484 456 "↑ without :async?, only this one" :font-size 12 :font-weight 600 :fill PINK))
    (repl-panel [{:i 0 :at 0 :s "(def out (async/chan 100))"}
                 {:i 1 :at 0 :s "(def f (flow/create-flow"}
                 {:i 2 :at 0 :s "         (machine-flow coffee"}
                 {:i 3 :at 0 :s "           {:out-ch out :opts {:async? true}})))"}
                 {:i 4 :at 0 :s "(flow/start f) (flow/resume f)"}
                 {:i 6 :at 4.7 :s "(flow/inject f [:machine :events]"}
                 {:i 7 :at 4.9 :s "  [{:id 1 :event [:BREW {}]"}
                 {:i 8 :at 5.0 :s "    :ctx {:_state :ready :credit 2 :water 3}}])"}
                 {:i 10 :at 10.2 :s "(<!! out)"}
                 {:i 11 :at 10.8 :s ";; => {:id 1 :event [:BREW {}] :entered :brewing" :kind :result}
                 {:i 12 :at 10.8 :s ";;     :done? false" :kind :result}
                 {:i 13 :at 10.8 :s ";;     :ctx {:_state :brewing :credit 2 :water 3}}" :kind :result}
                 {:i 14 :at 11.8 :s ";; brew! still running — the caller is free" :kind :trace}
                 {:i 16 :at 19.8 :s "(<!! out)"}
                 {:i 17 :at 20.4 :s ";; => {:id 1 :event [:on-done {:cup :espresso}]" :kind :result}
                 {:i 18 :at 20.4 :s ";;     :entered :served :done? true" :kind :result}
                 {:i 19 :at 20.4 :s ";;     :ctx {:_state :served :credit 0 :water 2" :kind :result}
                 {:i 20 :at 20.4 :s ";;           :cup :espresso}}" :kind :result}]))
   flow-glow-targets))

;;; Write them

(defn write! [file T repl steps scene]
  (binding [*T* T *repl* repl]
    (binding [*steps* (steps)]
      (spit file (scene))))
  (println "wrote" file))

(write! "docs/img/coffee-actions.svg" 25.5 actions-repl actions-steps actions-scene)
(write! "docs/img/coffee-invoke.svg" 31.5 invoke-repl invoke-steps invoke-scene)
(write! "docs/img/coffee-flow.svg" 28.0 flow-repl flow-steps flow-scene)
