(ns cleckers.rules-test
  (:require [clojure.test :refer [deftest is testing]]
            [cleckers.boards :as boards]
            [cleckers.rules :as r]))

(def rules r/american)

(defn- moves-from [pos cell]
  (filter #(= cell (:from %)) (r/legal-moves rules pos)))

(defn- paths [moves] (set (map :path moves)))

(defn- play-path
  "Plays [from & path] steps in turn; fails loudly on an illegal one."
  [pos steps]
  (reduce (fn [pos [from & path]]
            (let [m (first (filter #(= (vec path) (:path %)) (moves-from pos from)))]
              (assert m (str "no legal move " from " " (vec path)))
              (r/play rules pos m)))
          pos steps))

(def empty-row ". . . . . . . .")

(deftest helpers
  (is (= :light (r/opponent :dark)))
  (is (= :dark (r/opponent :light)))
  (is (= [:dark :dark :light :light nil] (map r/side [:d :D :l :L nil])))
  (is (= [false true false true] (map r/king? [:d :D :l :L])))
  (is (r/playing? 1))
  (is (not (r/playing? 0)))
  (is (r/playing? 56))
  (is (identical? rules (r/by-id :american))))

(deftest opening
  (let [{:keys [board to-move quiet] :as pos} (r/start rules)]
    (is (= :dark to-move))
    (is (= 0 quiet))
    (is (= 12 (count (filter #{:l} board))))
    (is (= 12 (count (filter #{:d} board))))
    (is (every? #{:l} (map board [1 3 5 7 8 10 12 14 17 19 21 23])))
    (is (every? #{:d} (map board [40 42 44 46 49 51 53 55 56 58 60 62])))
    (is (= 7 (count (r/legal-moves rules pos))))
    (is (nil? (r/result rules pos)))
    (is (= {:from 40 :path [33] :captures []} (first (r/legal-moves rules pos))))))

(def lone-men
  [". l . . . . . ."
   empty-row
   empty-row
   ". . . . d . . ."
   empty-row empty-row empty-row empty-row])

(deftest men-move-forward-only
  (is (= #{[19] [21]} (paths (moves-from (boards/position lone-men :dark) 28))))
  (is (= #{[8] [10]} (paths (moves-from (boards/position lone-men :light) 1)))))

(deftest kings-move-both-ways
  (let [pos (boards/position (assoc lone-men 3 ". . . . D . . .") :dark)]
    (is (= #{[19] [21] [35] [37]} (paths (moves-from pos 28))))))

(deftest capture-is-compulsory
  (let [pos (boards/position [empty-row empty-row empty-row empty-row
                              ". . . l . . . ."
                              ". . d . . . d ."
                              empty-row empty-row] :dark)]
    (is (= [{:from 42 :path [28] :captures [35]}] (r/legal-moves rules pos)))))

(def two-captures
  [empty-row
   ". . l . . . . ."
   ". . . l . . . ."
   empty-row
   ". l . . . l . ."
   "d . . . . . d ."
   empty-row empty-row])

(deftest choice-among-captures
  (let [pos (boards/position two-captures :dark)]
    (is (= [{:from 40 :path [26 12] :captures [33 19]}
            {:from 46 :path [28] :captures [37]}]
           (r/legal-moves rules pos)))))

(deftest multiple-jump-must-finish
  (let [moves (r/legal-moves rules (boards/position two-captures :dark))]
    (is (not-any? (fn [{:keys [from path]}]
                    (some #(and (= from (:from %))
                                (< (count path) (count (:path %)))
                                (= path (subvec (:path %) 0 (count path))))
                          moves))
                  moves))))

(def piece-behind
  [empty-row empty-row empty-row
   ". . d . . . . ."
   ". . . l . . . ."
   empty-row empty-row empty-row])

(deftest men-capture-forward-only
  (is (= #{[17] [19]} (paths (r/legal-moves rules (boards/position piece-behind :dark))))))

(deftest kings-capture-backwards
  (let [pos (boards/position (assoc piece-behind 3 ". . D . . . . .") :dark)]
    (is (= [{:from 26 :path [44] :captures [35]}] (r/legal-moves rules pos)))))

(deftest crowning-ends-the-move
  (let [pos (boards/position [empty-row
                              ". . l . l . . ."
                              ". d . . . . . ."
                              empty-row empty-row empty-row empty-row empty-row] :dark)
        moves (r/legal-moves rules pos)]
    (is (= [{:from 17 :path [3] :captures [10]}] moves))
    (let [after (r/play rules pos (first moves))]
      (is (= :D (get-in after [:board 3])))
      (is (= :l (get-in after [:board 12])))
      (is (nil? (get-in after [:board 10])))
      (is (= :light (:to-move after))))))

(deftest plain-move-crowns
  (let [pos (boards/position [empty-row
                              ". . d . . . . ."
                              empty-row empty-row empty-row empty-row
                              ". l . . . . . ."
                              empty-row] :dark)]
    (is (= :D (get-in (play-path pos [[10 1]]) [:board 1])))
    (is (= :L (get-in (play-path (assoc pos :to-move :light) [[49 56]]) [:board 56])))))

(deftest king-jump-returns-to-start
  (let [pos (boards/position [empty-row
                              empty-row
                              ". l . l . . . ."
                              empty-row
                              ". l . l . . . ."
                              ". . D . . . . ."
                              empty-row empty-row] :dark)
        moves (r/legal-moves rules pos)]
    (is (= [{:from 42 :path [24 10 28 42] :captures [33 17 19 35]}
            {:from 42 :path [28 10 24 42] :captures [35 19 17 33]}]
           moves))
    (is (every? #(apply distinct? (:captures %)) moves))
    (let [after (r/play rules pos (first moves))]
      (is (= :D (get-in after [:board 42])))
      (is (= 1 (count (remove nil? (:board after)))))
      (is (= {:winner :dark} (r/result rules after))))))

(deftest no-move-loses
  (testing "no pieces"
    (is (= {:winner :dark}
           (r/result rules (boards/position (assoc lone-men 0 empty-row) :light)))))
  (testing "every piece blocked"
    (let [pos (boards/position [empty-row empty-row empty-row empty-row empty-row empty-row
                                ". l . . . . . ."
                                "d . d . . . . ."] :light)]
      (is (= [] (r/legal-moves rules pos)))
      (is (= {:winner :dark} (r/result rules pos))))))

(def two-kings
  [". . . . . . . L"
   empty-row empty-row empty-row empty-row empty-row empty-row
   "D . . . . . . ."])

(def shuffle-there-and-back [[56 49] [7 14] [49 56] [14 7]])

(deftest draw-by-repetition
  (let [pos (boards/position two-kings :dark)
        twice (play-path pos shuffle-there-and-back)
        thrice (play-path twice shuffle-there-and-back)]
    (is (= (:board pos) (:board twice) (:board thrice)))
    (is (nil? (r/result rules twice)))
    (is (= {:draw :repetition} (r/result rules thrice)))))

(deftest draw-by-forty-moves
  (let [pos (assoc (boards/position two-kings :dark) :quiet 79)]
    (is (nil? (r/result rules pos)))
    (is (= {:draw :forty-moves} (r/result rules (play-path pos [[56 49]]))))))

(deftest quiet-count-resets
  (testing "a king move counts"
    (is (= 1 (:quiet (play-path (boards/position two-kings :dark) [[56 49]])))))
  (testing "a man move resets the count and the positions seen"
    (let [pos (assoc (boards/position lone-men :dark) :quiet 30 :seen {:old 2})
          after (play-path pos [[28 19]])]
      (is (= 0 (:quiet after)))
      (is (= {[(:board after) :light] 1} (:seen after)))))
  (testing "a capture resets the count"
    (let [pos (assoc (boards/position (assoc piece-behind 3 ". . D . . . . .") :dark) :quiet 30)]
      (is (= 0 (:quiet (play-path pos [[26 44]])))))))

(deftest play-rejects-illegal
  (let [pos (r/start rules)]
    (is (nil? (r/play rules pos {:from 40 :path [35] :captures []})))
    (is (nil? (r/play rules pos {:from 1 :path [8] :captures []})))
    (is (some? (r/play rules pos {:from 40 :path [33] :captures []}))))
  (testing "a plain move when a capture is on offer"
    (is (nil? (r/play rules (boards/position two-captures :dark)
                      {:from 46 :path [39] :captures []})))))

(deftest board-after-hops
  (let [pos (boards/position two-captures :dark)
        move {:from 40 :path [26 12] :captures [33 19]}
        b0 (r/board-after rules pos move 0)
        b1 (r/board-after rules pos move 1)
        b2 (r/board-after rules pos move 2)]
    (is (= (:board pos) b0))
    (is (= [nil :d nil :l nil] (map b1 [40 26 33 19 12])))
    (is (= [nil nil nil nil :d] (map b2 [40 26 33 19 12])))
    (is (= b2 (:board (r/play rules pos move))))))

(deftest crown-appears-with-the-last-hop
  (let [pos (boards/position [empty-row
                              ". . l . . . . ."
                              empty-row
                              ". . l . . . . ."
                              ". d . . . . . ."
                              empty-row empty-row empty-row] :dark)
        move (first (r/legal-moves rules pos))]
    (is (= {:from 33 :path [19 1] :captures [26 10]} move))
    (is (= :d ((r/board-after rules pos move 1) 19)))
    (is (= :D ((r/board-after rules pos move 2) 1)))))

(defn- perft [pos depth]
  (if (zero? depth)
    1
    (reduce + (map #(perft (r/play rules pos %) (dec depth)) (r/legal-moves rules pos)))))

(deftest perft-from-the-opening
  (is (= [7 49 302 1469 7361 36768]
         (map #(perft (r/start rules) %) (range 1 7)))))
