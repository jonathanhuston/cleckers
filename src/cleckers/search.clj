(ns cleckers.search
  "The computer player: negamax with alpha-beta pruning, deepened one ply at
  a time until a depth limit or until the caller's `stop?` says so.

  Pure. It sees the game only through the Rules protocol; the board itself
  is read only by the evaluation. There is no clock and no randomness here:
  time is the caller's `stop?` and shuffling the caller's `:order`.

  Adapted from Desdemona's search. What differs: a move is a map, not a
  cell; a finished game is scored from `result`, sooner wins counting for
  more; and a position where the side to move must capture is never judged
  by the evaluation, the search goes on until the captures are over."
  (:require [cleckers.rules :as r]))

(def ^:private infinity 10000000)

(def ^:private win
  "A decided game always outweighs any positional score."
  1000000)

;; ---------------------------------------------------------------- evaluation

(def ^:private man 100)
(def ^:private king 160)

(defn- centre? [row col]
  (and (< 1 row 6) (< 1 col 6)))

(defn- piece-value
  "What `piece` on `cell` is worth to its own side: material, plus a little
  for a man's progress up the board, for a man still guarding its back row,
  and for standing in the middle."
  [piece cell]
  (let [row (quot cell 8) col (rem cell 8)
        centre (if (centre? row col) 4 0)]
    (case piece
      :d (+ man centre (* 3 (- 7 row)) (if (= row 7) 10 0))
      :l (+ man centre (* 3 row) (if (= row 0) 10 0))
      (:D :L) (+ king centre centre))))

(defn american-eval
  "Score for the side to move: its pieces' values minus the opponent's. The
  side ahead also gains a little as pieces come off, so it trades down
  instead of shuffling towards the forty-move draw."
  [{:keys [board to-move]}]
  (loop [cell 0 mine 0 theirs 0 pieces 0]
    (if (< cell 64)
      (let [piece (board cell)]
        (cond
          (nil? piece) (recur (inc cell) mine theirs pieces)
          (= to-move (r/side piece))
          (recur (inc cell) (+ mine (piece-value piece cell)) theirs (inc pieces))
          :else
          (recur (inc cell) mine (+ theirs (piece-value piece cell)) (inc pieces))))
      (let [lead (- mine theirs)
            trade (* 3 (- 24 pieces))]
        (cond (> lead 50) (+ lead trade)
              (< lead -50) (- lead trade)
              :else lead)))))

(defn evaluator
  "The evaluation function for a rules id."
  [rules-id]
  (case rules-id
    :american american-eval))

;; ---------------------------------------------------------------- search

(defn- capture? [move]
  (pos? (count (:captures move))))

(defn- ordered
  "Captures that take the most first; plain moves as they come."
  [moves]
  (if (capture? (first moves))
    (sort-by #(- (count (:captures %))) moves)
    moves))

(defn- abandon! []
  (throw (ex-info "search stopped" {::abandon true})))

(defn- negamax-fn
  "The negamax function for one search: (negamax pos depth alpha beta ply)
  is the score of `pos` for its side to move. Counts nodes into `nodes`,
  sets `cut?` when a position is judged by evaluation rather than by the
  end of the game, and abandons the search when `stop?` (if any) says so."
  [rules evaluate stop? nodes cut?]
  (fn negamax [pos depth alpha beta ply]
    (vswap! nodes inc)
    (when (and stop? (stop?)) (abandon!))
    (let [moves (r/legal-moves rules pos)]
      (cond
        ;; Nothing to play: lost, and the later the better.
        (empty? moves) (- ply win)

        (r/result rules pos) 0

        (and (<= depth 0) (not (capture? (first moves))))
        (do (vreset! cut? true) (evaluate pos))

        :else
        (loop [[m & more] (ordered moves) alpha alpha best (- infinity)]
          (let [score (- (negamax (r/play rules pos m) (dec depth)
                                  (- beta) (- alpha) (inc ply)))
                best (max best score)
                alpha (max alpha best)]
            (if (or (>= alpha beta) (empty? more))
              best
              (recur more alpha best))))))))

(defn- search-root
  "Search every root move to `depth`; {:move m :score s}, ties going to the
  earliest move."
  [negamax rules pos moves depth]
  (loop [[m & more] moves alpha (- infinity) found nil]
    (let [score (- (negamax (r/play rules pos m) (dec depth) (- infinity) (- alpha) 1))
          [alpha found] (if (> score alpha) [score {:move m :score score}] [alpha found])]
      (if (seq more) (recur more alpha found) found))))

(defn- decided? [score]
  (> (abs score) (- win 1000)))

(defn best-move
  "The best move found for the side to move in `pos`:
  {:move m :depth d :score s :nodes n}, :score from the point of view of
  the side to move and :depth the deepest search completed; nil when there
  is no legal move.

  opts: :evaluate (required) (fn [pos]) -> score for the side to move;
  :max-depth (default 64); :stop? (fn []) -> true to stop (default never),
  called at every node of each depth after the first, a depth it stops
  being abandoned for the previous depth's answer; :order (default
  identity) applied to the root moves before the first depth, to vary the
  choice among moves that come out equal.

  Deepening also stops once a depth finds a forced win or loss, or is
  completed without judging any position by evaluation."
  [rules pos {:keys [evaluate max-depth stop? order]}]
  (let [moves (r/legal-moves rules pos)
        max-depth (or max-depth 64)
        order (or order identity)]
    (cond
      (empty? moves) nil

      (= 1 (count moves))
      {:move (first moves) :depth 0 :score 0 :nodes 0}

      :else
      (let [nodes (volatile! 0)
            cut? (volatile! false)]
        (loop [depth 1
               root (vec (ordered (order moves)))
               result nil]
          (if (> depth max-depth)
            result
            (let [negamax (negamax-fn rules evaluate (when (> depth 1) stop?) nodes cut?)
                  _ (vreset! cut? false)
                  found (try
                          (search-root negamax rules pos root depth)
                          (catch clojure.lang.ExceptionInfo e
                            (if (::abandon (ex-data e)) nil (throw e))))]
              (if (nil? found)
                (assoc result :nodes @nodes)
                (let [{:keys [move score]} found
                      result {:move move :depth depth :score score :nodes @nodes}]
                  (if (and @cut? (not (decided? score)))
                    (recur (inc depth) (into [move] (remove #{move}) root) result)
                    result))))))))))
