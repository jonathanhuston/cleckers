(ns cleckers.view
  "The window's contents: a pure function from the state to Humble UI
  elements. Everything it knows about the game comes from logic/squares,
  logic/status and logic/motion; it never asks the rules anything.

  The board is built from Humble UI's own components: a ui/grid of 64
  squares, pieces from rounded ui/rects, and the piece in motion (sliding,
  or carried by the mouse) on a layer above the grid, placed with
  ui/translate.

  `signals` is what the window keeps that is not the game's state:
    :*progress  a signal, {:id :t}: how far the hop with that id has slid
    :*drag      a signal, {:dx :dy}: how far, in points, the mouse has
                moved since it went down on the board
    :*over      an atom: the cell the pointer is over, or nil"
  (:require [cleckers.logic :as logic]
            [io.github.humbleui.ui :as ui]))

;; ------------------------------------------------------------------ colours

(def page 0xFF000000)
(def play-square 0xFF161616)
(def gold 0xFFB3825C)
(def gold-bright 0xFFD9A77F)
(def dark 0xFF87421F)
(def dark-groove 0xFF5E2C13)
(def light 0xFFE0C299)
(def light-groove 0xFFB89C74)
(def blue 0xFF264DB3)
(def frame 0xFF3A2A1E)
(def shadow 0x80000000)

;; ------------------------------------------------------------------- pieces

(defn- crown-svg [colour]
  (.getBytes
   (str "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 100\">"
        "<path d=\"M12 80 L12 30 L33 54 L50 16 L67 54 L88 30 L88 80 Z\" fill=\"" colour "\"/>"
        "</svg>")
   "UTF-8"))

;; ui/svg keeps its image for as long as :src is the same object, so the
;; two crowns are made once.
(def ^:private gold-crown (crown-svg "#b3825c"))
(def ^:private dark-crown (crown-svg "#87421f"))

(defn- inset
  "`child` inside a margin that is `fraction` of one square. Humble UI
  hands a dimension function the size of the container, which inside the
  board is the whole board: `squares` says how many squares across that
  container is (8 in the grid, 1 on the layer where a piece slides)."
  ([fraction child] (inset fraction 8 child))
  ([fraction squares child]
   [ui/padding {:padding (fn [{:keys [width]}] (* fraction (/ width squares)))} child]))

(defn- disc [paint]
  [ui/rect {:radius 10000 :paint paint} [ui/gap]])

(defn piece-view
  "A man or a king: a disc with grooves, a gold rim on Dark so it reads
  against the black squares, and a crown on a king. `squares` as for
  `inset`."
  ([piece] (piece-view piece 8))
  ([piece squares]
   (let [dark? (contains? #{:d :D} piece)
         king? (contains? #{:D :L} piece)
         groove {:stroke (if dark? dark-groove light-groove) :width 1.5}]
     [ui/stack
      (inset 0.11 squares [ui/translate {:dy 2} (disc {:fill shadow})])
      (inset 0.11 squares (disc {:fill (if dark? dark light)}))
      (when dark? (inset 0.12 squares (disc {:stroke gold :width 1.5})))
      (inset 0.2 squares (disc groove))
      (if king?
        (inset 0.3 squares [ui/svg {:src (if dark? gold-crown dark-crown)}])
        (inset 0.29 squares (disc groove)))])))

;; ------------------------------------------------------------------- motion

(defn- ease
  "Slow out of the start and into the end."
  [t]
  (let [t (max 0.0 (min 1.0 (double t)))]
    (* t t (- 3.0 (* 2.0 t)))))

(defn- progress-of
  "How far the hop `motion` has got, 0 to 1. The progress signal holds
  {:id :t} and counts only for the hop it was started for, so a new hop
  never shows a frame at the old hop's position."
  [motion *progress]
  (let [{:keys [id t]} @*progress]
    (if (= id (:id motion)) (or t 0) 0)))

(defn- screen-cell
  "[row col] on screen of a cell: the board is turned round when Light is
  at the bottom."
  [cell flipped?]
  (let [cell (if flipped? (- 63 cell) cell)]
    [(quot cell 8) (rem cell 8)]))

(ui/defcomp moving-piece
  "The piece in motion, drawn over the grid. Only this component reads the
  progress signal, so only it is rendered again on each tick."
  [motion flipped? *progress]
  (let [t (ease (progress-of motion *progress))
        [r0 c0] (screen-cell (:from motion) flipped?)
        [r1 c1] (screen-cell (:to motion) flipped?)
        col (+ c0 (* t (- c1 c0)))
        row (+ r0 (* t (- r1 r0)))]
    [ui/translate {:dx (fn [{:keys [width]}] (* width (/ col 8.0)))
                   :dy (fn [{:keys [height]}] (* height (/ row 8.0)))}
     [ui/align {:x :left :y :top}
      [ui/size {:width (fn [{:keys [width]}] (/ width 8.0))
                :height (fn [{:keys [height]}] (/ height 8.0))}
       [piece-view (:piece motion) 1]]]]))

(ui/defcomp jumped-piece
  "The piece being jumped: it stays until the jumper is half-way over."
  [piece motion *progress]
  (if (< (progress-of motion *progress) 0.5)
    [piece-view piece]
    [ui/gap]))

(ui/defcomp carried-piece
  "The piece the mouse is carrying, drawn over the grid as far from its
  square as the mouse has moved since picking it up. Only this component
  reads the drag signal."
  [carry flipped? *drag]
  (let [{:keys [dx dy]} @*drag
        [row col] (screen-cell (:cell carry) flipped?)]
    [ui/translate {:dx (fn [{:keys [width]}] (+ (* width (/ col 8.0)) dx))
                   :dy (fn [{:keys [height]}] (+ (* height (/ row 8.0)) dy))}
     [ui/align {:x :left :y :top}
      [ui/size {:width (fn [{:keys [width]}] (/ width 8.0))
                :height (fn [{:keys [height]}] (/ height 8.0))}
       [piece-view (:piece carry) 1]]]]))

;; -------------------------------------------------------------------- board

(defn- square-view
  "One square. It says when the mouse goes down on it, and keeps `*over`
  up to date, so that when the button comes up anywhere the window knows
  which square, if any, the pointer is on. Humble UI gives every square
  every mouse event, so nothing here works a cell out from coordinates."
  [sq motion dispatch {:keys [*progress *drag *over]}]
  (let [{:keys [cell playing? piece selected? target? must-capture? last-move? moving?]} sq]
    [ui/mouse-listener
     {:on-button (fn [e]
                   (when (and (:pressed? e) (= :primary (:button e)))
                     (reset! *over cell)
                     (reset! *drag {:dx 0 :dy 0})
                     (dispatch {:event :square-pressed :cell cell}))
                   nil)
      :on-move (fn [_] (reset! *over cell) nil)
      :on-out (fn [_] (compare-and-set! *over cell nil) nil)}
     [ui/stack
      [ui/rect {:paint {:fill (if playing? play-square gold)}} [ui/gap]]
      (when last-move? (inset 0.035 [ui/rect {:paint {:stroke blue :width 2.5}} [ui/gap]]))
      (when selected? (inset 0.035 [ui/rect {:paint {:stroke blue :width 4}} [ui/gap]]))
      (cond
        (or (nil? piece) moving?) nil
        (= cell (:captured motion)) [jumped-piece piece motion *progress]
        :else [piece-view piece])
      (when must-capture? (inset 0.06 (disc {:stroke blue :width 3})))
      (when target? (inset 0.37 (disc {:fill blue})))]]))

(def ^:private eighths (vec (repeat 8 {:stretch 1})))

(defn- board-view [state dispatch {:keys [*progress *drag] :as signals}]
  (let [flipped? (= :light (logic/bottom-side state))
        squares (logic/squares state)
        motion (logic/motion state)
        carry (logic/carried state)
        side (fn [{:keys [width height]}] (min width height))]
    [ui/center
     [ui/size {:width side :height side}
      [ui/rect {:paint {:fill frame}}
       [ui/padding {:padding 5}
        ;; ui/draggable reports how far the mouse has moved since it went
        ;; down inside the board; the carried piece is drawn that far from
        ;; its square.
        [ui/draggable {:on-drag (fn [e]
                                  (let [delta (:delta-start e)]
                                    (reset! *drag {:dx (:x delta) :dy (:y delta)})))}
         [ui/stack
          [ui/grid {:cols eighths :rows eighths}
           (for [sq (if flipped? (rseq squares) squares)]
             [square-view sq motion dispatch signals])]
          (when motion
            [moving-piece motion flipped? *progress])
          (when carry
            [carried-piece carry flipped? *drag])]]]]]]))

;; ----------------------------------------------------------------- controls

(defn- text [opts s]
  [ui/label (merge {:paint {:fill gold} :font-cap-height 11} opts) s])

(defn- pill
  "A rounded button: filled when `on?`, outlined otherwise, brighter under
  the mouse."
  [label on? on-click]
  [ui/clickable {:on-click (fn [_] (on-click))}
   (fn [state]
     (let [colour (if (:hovered state) gold-bright gold)]
       [ui/rect {:radius 6 :paint (if on? {:fill colour} {:stroke colour :width 1.5})}
        [ui/padding {:horizontal 12 :vertical 9}
         [ui/label {:paint {:fill (if on? page colour)} :font-cap-height 11} label]]]))])

(defn- choice
  "A caption and a row of pills, the current one filled."
  [caption options current on-pick]
  [ui/row {:gap 6}
   [ui/align {:y :center} (text {} caption)]
   [ui/gap {:width 4}]
   (for [[value label] options]
     [pill label (= value current) #(on-pick value)])])

(defn- controls-view [state dispatch]
  (let [human (logic/bottom-side state)]
    [ui/column {:gap 12}
     [ui/row {:gap 8}
      [pill "New Game" false #(dispatch {:event :new-game})]
      [pill "Undo" false #(dispatch {:event :undo})]
      ^{:stretch 1} [ui/gap]
      (choice "Level" (for [n [1 2 3 4 5]] [n (str n)]) (:level state)
              #(dispatch {:event :set-level :level %}))]
     [ui/row {:gap 8}
      (choice "You play" [[:dark "Dark"] [:light "Light"]] human
              #(dispatch {:event :set-side :side %}))
      ^{:stretch 1} [ui/gap]
      (choice "Show moves" [[true "On"] [false "Off"]] (:show-moves? state)
              #(when (not= % (:show-moves? state))
                 (dispatch {:event :toggle-show-moves})))]]))

(defn- status-view [state]
  (let [{:keys [text dark light]} (logic/status state)]
    [ui/row
     [ui/align {:y :center}
      [ui/label {:paint {:fill gold} :font-cap-height 17} text]]
     ^{:stretch 1} [ui/gap]
     [ui/align {:y :center}
      [ui/label {:paint {:fill gold} :font-cap-height 11}
       (str "Dark " dark "    Light " light)]]]))

;; --------------------------------------------------------------------- keys

(defn key->event
  "The event for a key press, or nil: N or Command-N for a new game, U or
  Command-Z to undo, M for Show Moves."
  [{:keys [key modifiers]}]
  (let [command? (contains? (set modifiers) :mac-command)
        plain? (empty? (disj (set modifiers) :caps-lock))]
    (cond
      (and (= key :n) (or plain? command?)) {:event :new-game}
      (and (= key :u) plain?) {:event :undo}
      (and (= key :z) command?) {:event :undo}
      (and (= key :m) plain?) {:event :toggle-show-moves})))

;; ------------------------------------------------------------------- screen

(defn screen
  "The whole window. `dispatch` takes an event map; `signals` is described
  at the top of this namespace."
  [state dispatch signals]
  [ui/key-listener {:on-key-down (fn [e] (when-let [event (key->event e)]
                                           (dispatch event)
                                           true))}
   ;; The mouse button coming up, anywhere in the window, ends a click or a
   ;; drag. Heard before the children hear it (:capture?), and passed on.
   [ui/event-listener
    {:event :mouse-button
     :capture? true
     :on-event (fn [e _ctx]
                 (when (and (not (:pressed? e)) (= :primary (:button e)))
                   (dispatch {:event :pointer-released :cell @(:*over signals)}))
                 nil)}
    [ui/rect {:paint {:fill page}}
     [ui/padding {:padding 24}
      [ui/column {:gap 18}
       [status-view state]
       ^{:stretch 1} [board-view state dispatch signals]
       [controls-view state dispatch]]]]]])
