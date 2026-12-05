(ns cleckers.rules
  "The rules of the game behind one small interface, so a variant can be
  added as a second implementation without touching the search, the logic
  or the view.

  A position is {:board [64 cells] :to-move :dark|:light :quiet n :seen {..}}.
  Cell index = row * 8 + column, row 0 at the top. A cell is nil or a piece:
  :d and :l are men, :D and :L kings. Dark starts on rows 5 to 7 and moves up.
  :quiet is the number of plies since the last capture or move by a man, and
  :seen counts how often each [board to-move] has occurred since then, the
  current one included: together they are what the draw rules need.

  A move is {:from cell :path [cells] :captures [cells]}: the cells landed
  on in order (one for a plain move, one per hop for a capture) and the cells
  jumped, in the same order.")

(defprotocol Rules
  (start [r] "The opening position.")
  (legal-moves [r pos]
    "A vector of moves, ascending by :from and then by :path; empty when the
    side to move cannot move.")
  (play [r pos move]
    "The next position, with the opponent to move; nil when `move` is not
    legal.")
  (result [r pos]
    "nil while the game goes on; {:winner side} or {:draw reason}.")
  (board-after [r pos move n]
    "The board as it stands after the first n hops of a legal move: for
    display only."))

(defn opponent [side]
  (if (= side :dark) :light :dark))

(defn side [piece]
  (case piece (:d :D) :dark (:l :L) :light nil))

(defn king? [piece]
  (or (= piece :D) (= piece :L)))

(defn playing?
  "True for the dark squares, the ones the game is played on."
  [cell]
  (odd? (+ (quot cell 8) (rem cell 8))))

;; ------------------------------------------------------------ American rules

(def ^:private up [[-1 -1] [-1 1]])
(def ^:private down [[1 -1] [1 1]])

(def ^:private directions
  "Ordered so that the cells stepped to come out ascending."
  {:d up :l down :D (into up down) :L (into up down)})

(defn- cell-at [row col]
  (when (and (< -1 row 8) (< -1 col 8))
    (+ (* row 8) col)))

(def ^:private steps
  "piece -> cell -> [[adjacent beyond] ...]: for each direction the piece
  may go in, the next cell and the one beyond it (nil when off the board)."
  (into {}
        (for [[piece dirs] directions]
          [piece
           (vec (for [cell (range 64)
                      :let [row (quot cell 8) col (rem cell 8)]]
                  (vec (for [[dr dc] dirs
                             :let [adjacent (cell-at (+ row dr) (+ col dc))]
                             :when adjacent]
                         [adjacent (cell-at (+ row dr dr) (+ col dc dc))]))))])))

(defn- crowns?
  "True when a man of this kind landing on `cell` becomes a king."
  [piece cell]
  (or (and (= piece :d) (< cell 8))
      (and (= piece :l) (>= cell 56))))

(defn- crowned [piece]
  (case piece :d :D :l :L piece))

(defn- jumps
  "Every maximal capture for `piece` now standing on `cell`, appended to
  the transient `out`. `board` has the piece lifted off its starting cell
  and the pieces already jumped removed, so nothing is jumped twice and a
  king may come back through the cell it started on. `tag` is the metadata
  each move carries."
  [out board piece enemy from cell path captures tag]
  (let [before (count out)
        out (reduce
             (fn [out [adjacent beyond]]
               (if (and beyond
                        (nil? (board beyond))
                        (= enemy (side (board adjacent))))
                 (let [path (conj path beyond)
                       captures (conj captures adjacent)]
                   (if (crowns? piece beyond)
                     (conj! out (with-meta {:from from :path path :captures captures} tag))
                     (jumps out (assoc board adjacent nil) piece enemy
                            from beyond path captures tag)))
                 out))
             out
             ((steps piece) cell))]
    (if (and (= before (count out)) (seq path))
      (conj! out (with-meta {:from from :path path :captures captures} tag))
      out)))

(defn- generate
  "All legal moves for the side to move: the captures when there are any,
  otherwise the plain moves. Each move carries the position it was made
  for as metadata, so `play` can trust it without generating again."
  [{:keys [board to-move] :as pos}]
  (let [enemy (opponent to-move)
        tag {::for pos}
        captures
        (persistent!
         (reduce
          (fn [out cell]
            (let [piece (board cell)]
              (if (= to-move (side piece))
                (jumps out (assoc board cell nil) piece enemy cell cell [] [] tag)
                out)))
          (transient [])
          (range 64)))]
    (if (seq captures)
      captures
      (persistent!
       (reduce
        (fn [out cell]
          (let [piece (board cell)]
            (if (= to-move (side piece))
              (reduce (fn [out [adjacent _]]
                        (if (nil? (board adjacent))
                          (conj! out (with-meta {:from cell :path [adjacent] :captures []} tag))
                          out))
                      out
                      ((steps piece) cell))
              out)))
        (transient [])
        (range 64))))))

(defn- board-after-hops [board {:keys [from path captures]} n]
  (if (zero? n)
    board
    (let [piece (board from)
          to (path (dec n))
          piece (if (and (= n (count path)) (crowns? piece to)) (crowned piece) piece)]
      (-> (reduce #(assoc %1 %2 nil) board (subvec captures 0 (min n (count captures))))
          (assoc from nil)
          (assoc to piece)))))

(defn- opening-board []
  (vec (for [cell (range 64)
             :let [row (quot cell 8)]]
         (when (playing? cell)
           (cond (< row 3) :l
                 (> row 4) :d)))))

(defn- seen-key [board to-move] [board to-move])

(defrecord AmericanRules [cache]
  Rules
  (start [_]
    (let [board (opening-board)]
      {:board board :to-move :dark :quiet 0 :seen {(seen-key board :dark) 1}}))

  (legal-moves [_ pos]
    ;; The last answer is kept, by identity: the search asks for a
    ;; position's moves and then for its result. A miss only costs the
    ;; work again.
    (let [[cached-pos cached-moves] @cache]
      (if (identical? cached-pos pos)
        cached-moves
        (let [moves (generate pos)]
          (reset! cache [pos moves])
          moves))))

  (play [r {:keys [board to-move quiet seen] :as pos} move]
    (when (or (identical? pos (::for (meta move)))
              (some #(= move %) (legal-moves r pos)))
      (let [piece (board (:from move))
            board' (board-after-hops board move (count (:path move)))
            to-move' (opponent to-move)
            lasting? (or (seq (:captures move)) (not (king? piece)))
            k (seen-key board' to-move')]
        {:board board'
         :to-move to-move'
         :quiet (if lasting? 0 (inc quiet))
         :seen (if lasting? {k 1} (update seen k (fnil inc 0)))})))

  (result [r {:keys [board to-move quiet seen] :as pos}]
    (cond
      (empty? (legal-moves r pos)) {:winner (opponent to-move)}
      (>= (get seen (seen-key board to-move) 0) 3) {:draw :repetition}
      (>= quiet 80) {:draw :forty-moves}))

  (board-after [_ pos move n]
    (board-after-hops (:board pos) move n)))

(def american (->AmericanRules (atom nil)))

(def by-id {:american american})
