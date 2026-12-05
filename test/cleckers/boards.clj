(ns cleckers.boards
  "Positions for tests and scripts, from eight rows of text.

  Each row is eight tokens separated by spaces: d and l are men, D and L
  kings, . is empty. Row 0 comes first; Dark moves up the board."
  (:require [clojure.string :as str]))

(defn board [rows]
  (assert (= 8 (count rows)) "eight rows")
  (vec (for [row rows
             token (let [tokens (str/split (str/trim row) #"\s+")]
                     (assert (= 8 (count tokens)) (str "eight cells in: " row))
                     tokens)]
         (case token "." nil "d" :d "D" :D "l" :l "L" :L))))

(defn position
  "A position with `to-move` to play, no quiet plies behind it, seen once."
  [rows to-move]
  (let [b (board rows)]
    {:board b :to-move to-move :quiet 0 :seen {[b to-move] 1}}))
