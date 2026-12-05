(ns cleckers.logic
  "The game as a pure function: (step state event) -> [state effects].

  State:
    :rules-id     which rules (see cleckers.rules/by-id)
    :pos          the position; a move is played into it only once its last
                  hop has finished sliding
    :history      [{:pos :last-move}], one before each human move, for undo
    :players      {:dark :human|:computer :light ...}
    :level        1 to 5
    :show-moves?  whether landing squares and must-capture rings are marked
    :selected     the cell the piece being moved started on, or nil
    :hops         the cells it has landed on so far in this move
    :anim         nil, or the hop now sliding: {:id :move :hop :ms :auto?}
    :last-move    the computer's last move, until the human moves again
    :picked-up?   the human has picked up a piece since that move: its marks
                  are no longer shown
    :pressed      the cell the mouse button went down on, until it comes up
    :dragging?    the piece in hand is being carried by the mouse
    :was-in-hand? the piece now carried was already in hand when pressed
    :thinking?    a search is out
    :game-id :search-id :anim-id   counters for dropping stale replies

  Events are maps with :event:
    {:event :square-clicked :cell n}   :new-game   :undo
    {:event :square-pressed :cell n}   {:event :pointer-released :cell n|nil}
    {:event :set-level :level n}   {:event :set-side :side s}   :toggle-show-moves
    {:event :search-done :move m :search-id n :game-id n}
    {:event :anim-done :anim-id n}

  Effects are vectors:
    [:search {:rules-id :pos :max-depth :budget-ms :min-ms :search-id :game-id}]
    [:cancel-search]   [:after ms event]   [:save-prefs prefs]

  Time is always an effect: nothing here reads a clock."
  (:require [cleckers.rules :as r]))

(def default-rules-id :american)

(def default-prefs
  {:players {:dark :human :light :computer} :level 3 :show-moves? true})

(def levels
  "Search limits for each strength. Level 5 goes as deep as its time allows."
  {1 {:max-depth 1 :budget-ms 500}
   2 {:max-depth 3 :budget-ms 500}
   3 {:max-depth 5 :budget-ms 1000}
   4 {:max-depth 8 :budget-ms 1500}
   5 {:max-depth 64 :budget-ms 2000}})

(def hop-ms "How long one hop takes to slide." 220)

(def think-ms "The least time before the computer's reply shows." 450)

;; ------------------------------------------------------------------- prefs

(def ^:private player-choices
  #{{:dark :human :light :computer} {:dark :computer :light :human}})

(defn clean-prefs
  "Valid prefs from anything read back from disk: each key keeps its value
  when that is valid and takes the default otherwise."
  [x]
  (let [x (if (map? x) x {})
        {:keys [players level show-moves?]} x]
    {:players (if (contains? player-choices players) players (:players default-prefs))
     :level (if (contains? levels level) level (:level default-prefs))
     :show-moves? (if (boolean? show-moves?) show-moves? (:show-moves? default-prefs))}))

(defn prefs [s]
  (select-keys s [:players :level :show-moves?]))

;; ----------------------------------------------------------------- reading

(defn- rules [s] (r/by-id (:rules-id s)))

(defn- mover [s] (get-in s [:pos :to-move]))

(defn- human-turn? [s] (= :human (get-in s [:players (mover s)])))

(defn- result [s] (r/result (rules s) (:pos s)))

(defn- legal [s] (r/legal-moves (rules s) (:pos s)))

(defn- candidates
  "The legal moves that start on the selected cell and begin with the hops
  made so far."
  [s]
  (let [{:keys [selected hops]} s
        n (count hops)]
    (when selected
      (filter (fn [{:keys [from path]}]
                (and (= from selected)
                     (>= (count path) n)
                     (= hops (subvec path 0 n))))
              (legal s)))))

(defn- human-side
  "The side the one human plays; nil when there are two or none."
  [s]
  (let [humans (keep (fn [[side kind]] (when (= kind :human) side)) (:players s))]
    (when (= 1 (count humans)) (first humans))))

(defn bottom-side
  "The side shown at the bottom of the board."
  [s]
  (or (human-side s) :dark))

(defn- idle?
  "True when a click on the board may do something."
  [s]
  (and (nil? (:anim s))
       (not (:thinking? s))
       (human-turn? s)
       (nil? (result s))))

(defn- display-board
  "The board as it should be drawn: the position, with the hops of the move
  in progress applied. While a hop slides, the board is the one before it."
  [s]
  (let [{:keys [pos anim hops]} s]
    (cond
      anim (r/board-after (rules s) pos (:move anim) (:hop anim))
      (seq hops) (r/board-after (rules s) pos (first (candidates s)) (count hops))
      :else (:board pos))))

(defn motion
  "The hop now sliding, for the view: {:id :piece :from :to :captured :ms};
  nil when nothing moves."
  [s]
  (when-let [{:keys [id move hop ms]} (:anim s)]
    (let [{:keys [from path captures]} move
          start (if (zero? hop) from (path (dec hop)))]
      {:id id
       :piece ((display-board s) start)
       :from start
       :to (path hop)
       :captured (get captures hop)
       :ms ms})))

(defn carried
  "The piece the mouse is carrying, for the view: {:piece :cell}, the cell
  being the one it was picked up from; nil when none is."
  [s]
  (when (:dragging? s)
    (let [cell (or (peek (:hops s)) (:selected s))]
      {:piece ((display-board s) cell) :cell cell})))

(defn squares
  "The 64 squares in cell order, as plain data for the view:
  {:cell :playing? :piece :selected? :target? :must-capture? :last-move? :moving?}
  :moving? means the piece is drawn elsewhere, sliding or carried, and its
  square should be shown empty."
  [s]
  (let [{:keys [selected hops anim show-moves? last-move picked-up?]} s
        board (display-board s)
        idle (idle? s)
        held (when (and idle selected) (or (peek hops) selected))
        targets (if (and idle selected show-moves?)
                  (into #{} (map #(get (:path %) (count hops))) (candidates s))
                  #{})
        moves (when (and idle show-moves? (empty? hops)) (legal s))
        must (if (seq (:captures (first moves)))
               (into #{} (map :from) moves)
               #{})
        marked (if (and last-move show-moves? (not picked-up?))
                 #{(:from last-move) (peek (:path last-move))}
                 #{})
        moving (or (:from (motion s)) (:cell (carried s)))]
    (mapv (fn [cell]
            {:cell cell
             :playing? (r/playing? cell)
             :piece (board cell)
             :selected? (= cell held)
             :target? (contains? targets cell)
             :must-capture? (contains? must cell)
             :last-move? (contains? marked cell)
             :moving? (= cell moving)})
          (range 64))))

(defn- win-text
  "Who won and why: the loser has no pieces left, or cannot move."
  [outcome me board]
  (let [winner (:winner outcome)
        loser (r/opponent winner)
        gone? (not-any? #(= loser (r/side %)) board)
        side-name {:dark "Dark" :light "Light"}]
    (cond
      (nil? me) (str (side-name winner) " wins: " (side-name loser)
                     (if gone? " has no pieces left" " cannot move"))
      (= me winner) (str "You win: " (side-name loser)
                         (if gone? " has no pieces left" " cannot move"))
      :else (str "Cleckers wins: you " (if gone? "have no pieces left" "cannot move")))))

(defn status
  "What the line above the board says, and how many pieces each side has."
  [s]
  (let [board (display-board s)
        outcome (result s)
        text (cond
               (= :repetition (:draw outcome)) "Draw by repetition"
               (= :forty-moves (:draw outcome)) "Draw: 40 moves without a capture"
               outcome (win-text outcome (human-side s) board)
               (not (human-turn? s)) "Thinking…"
               (and (seq (:hops s)) (nil? (:anim s))) "Keep jumping"
               (seq (:captures (first (legal s)))) "You must capture"
               :else "Your move")]
    {:text text
     :dark (count (filter #(= :dark (r/side %)) board))
     :light (count (filter #(= :light (r/side %)) board))}))

;; ------------------------------------------------------------------ moving

(defn- request-search
  "Ask for the computer's move at the current level."
  [s]
  (let [s (-> s (assoc :thinking? true) (update :search-id inc))
        {:keys [max-depth budget-ms]} (levels (:level s))]
    [s [[:search {:rules-id (:rules-id s) :pos (:pos s)
                  :max-depth max-depth :budget-ms budget-ms :min-ms think-ms
                  :search-id (:search-id s) :game-id (:game-id s)}]]]))

(defn- next-turn
  "After a move, or at the start of a game: the computer is asked for its
  move when it is its turn and the game is not over."
  [s]
  (if (and (nil? (result s)) (not (human-turn? s)))
    (request-search s)
    [s []]))

(defn- start-hop
  "Begin sliding hop number `hop` of `move`."
  [s move hop auto?]
  (let [id (inc (:anim-id s))]
    [(assoc s :anim-id id :anim {:id id :move move :hop hop :ms hop-ms :auto? auto?})
     [[:after hop-ms {:event :anim-done :anim-id id}]]]))

(defn- commit
  "Play `move` into the position, its last hop having finished."
  [s move]
  (let [human? (human-turn? s)
        s (cond-> s
            human? (update :history conj (select-keys s [:pos :last-move])))]
    (next-turn (assoc s
                      :pos (r/play (rules s) (:pos s) move)
                      :selected nil :hops [] :anim nil
                      :last-move (when-not human? move)
                      :picked-up? false))))

(defn- after-human-hop
  "The human's hop has landed (`:hops` already holds it): the move is played
  when no legal move goes further, and otherwise waits for the next hop."
  [s]
  (let [made (count (:hops s))
        going (candidates s)]
    (if (every? #(= made (count (:path %))) going)
      (commit s (first going))
      [(assoc s :anim nil) []])))

(def ^:private mouse-up
  "The mouse's part of the state when no button is down."
  {:pressed nil :dragging? false :was-in-hand? false})

(defn- start-game [s]
  (let [was-thinking? (:thinking? s)
        s (-> s
              (assoc :pos (r/start (rules s))
                     :history [] :selected nil :hops [] :anim nil
                     :last-move nil :picked-up? false :thinking? false)
              (merge mouse-up)
              (update :game-id inc)
              (update :search-id inc)
              (update :anim-id inc))
        [s effects] (next-turn s)]
    [s (into (if was-thinking? [[:cancel-search]] []) effects)]))

(defn init
  "The state at launch, from saved prefs: [state effects]."
  [saved]
  (start-game (merge {:rules-id default-rules-id
                      :game-id 0 :search-id 0 :anim-id 0 :thinking? false}
                     (clean-prefs saved))))

;; ------------------------------------------------------------------ events

(defmulti step
  "(step state event) -> [state effects]"
  (fn [_state event] (:event event)))

(defmethod step :default [s _] [s []])

(defmethod step :square-clicked [s {:keys [cell]}]
  (if-not (idle? s)
    [s []]
    (let [{:keys [selected hops]} s
          n (count hops)
          onward (first (filter #(= cell (get (:path %) n)) (candidates s)))]
      (cond
        ;; A landing square of the piece in hand: make that hop.
        onward
        (start-hop (update s :hops conj cell) onward n false)

        ;; In the middle of a multiple jump nothing else can be done.
        (pos? n) [s []]

        ;; The piece in hand again, or somewhere it cannot go: put it down.
        (= cell selected) [(assoc s :selected nil) []]

        ;; Another piece that can move: pick it up instead.
        (some #(= cell (:from %)) (legal s)) [(assoc s :selected cell :picked-up? true) []]

        :else [(assoc s :selected nil) []]))))

(defmethod step :anim-done [s {:keys [anim-id]}]
  (let [{:keys [id move hop auto?]} (:anim s)]
    (if (not= id anim-id)
      [s []]
      (let [done (inc hop)
            last? (= done (count (:path move)))]
        (cond
          ;; The computer's move runs on by itself.
          (and auto? (not last?)) (start-hop s move done true)
          auto? (commit s move)
          :else (after-human-hop s))))))

;; Drag and drop. The mouse going down and coming up arrive as two events.
;; Down and up on the same square is a click and does what a click always
;; did; down on a piece that can move picks it up and carries it, and up on
;; one of its landing squares drops it there with no slide.

(defmethod step :square-pressed [s {:keys [cell]}]
  (if-not (idle? s)
    [s []]
    (let [{:keys [selected hops]} s
          in-hand (when selected (or (peek hops) selected))
          grab? (if (seq hops)
                  (= cell in-hand)
                  (some #(= cell (:from %)) (legal s)))]
      (if grab?
        [(assoc s
                :selected (if (seq hops) selected cell)
                :picked-up? true
                :pressed cell :dragging? true :was-in-hand? (= cell in-hand))
         []]
        [(assoc s :pressed cell :dragging? false :was-in-hand? false) []]))))

(defmethod step :pointer-released [s {:keys [cell]}]
  (let [{:keys [pressed dragging? was-in-hand? hops]} s
        s (merge s mouse-up)
        n (count hops)]
    (cond
      (or (nil? pressed) (not (idle? s))) [s []]

      ;; Nothing was being carried: a click, if it came up where it went down.
      (not dragging?)
      (if (= cell pressed) (step s {:event :square-clicked :cell cell}) [s []])

      ;; Put back where it was picked up: a click on the piece. One that was
      ;; already in hand is put down, unless it is in the middle of a jump.
      (= cell pressed)
      [(if (and was-in-hand? (zero? n)) (assoc s :selected nil) s) []]

      ;; Dropped on one of its landing squares: the hop is made at once.
      (and cell (some #(= cell (get (:path %) n)) (candidates s)))
      (after-human-hop (update s :hops conj cell))

      ;; Dropped anywhere else: it goes back, still in hand.
      :else [s []])))

(defmethod step :search-done [s {:keys [move search-id game-id]}]
  (if (and (:thinking? s)
           (= search-id (:search-id s))
           (= game-id (:game-id s))
           (some #(= move %) (legal s)))
    (start-hop (assoc s :thinking? false) move 0 true)
    [s []]))

(defmethod step :new-game [s _]
  (start-game s))

(defmethod step :undo [s _]
  (cond
    ;; A move being entered, sliding or between hops: take it back.
    (seq (:hops s))
    [(-> s (assoc :selected nil :hops [] :anim nil) (merge mouse-up) (update :anim-id inc)) []]

    (empty? (:history s)) [s []]

    :else
    (let [{:keys [pos last-move]} (peek (:history s))]
      [(-> s
           (assoc :pos pos :last-move last-move :picked-up? false
                  :selected nil :hops [] :anim nil :thinking? false)
           (merge mouse-up)
           (update :history pop)
           (update :search-id inc)
           (update :anim-id inc))
       (if (:thinking? s) [[:cancel-search]] [])])))

(defmethod step :set-level [s {:keys [level]}]
  (if (and (contains? levels level) (not= level (:level s)))
    (let [s (assoc s :level level)]
      [s [[:save-prefs (prefs s)]]])
    [s []]))

(defmethod step :set-side [s {:keys [side]}]
  (let [players (if (= side :light)
                  {:dark :computer :light :human}
                  {:dark :human :light :computer})]
    (if (or (not (#{:dark :light} side)) (= players (:players s)))
      [s []]
      (let [[s effects] (start-game (assoc s :players players))]
        [s (into [[:save-prefs (prefs s)]] effects)]))))

(defmethod step :toggle-show-moves [s _]
  (let [s (update s :show-moves? not)]
    [s [[:save-prefs (prefs s)]]]))
