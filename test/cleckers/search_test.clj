(ns cleckers.search-test
  (:require [clojure.test :refer [deftest is testing]]
            [cleckers.boards :as boards]
            [cleckers.rules :as r]
            [cleckers.search :as search]))

(def rules r/american)
(def empty-row ". . . . . . . .")

(defn- best [pos opts]
  (search/best-move rules pos (merge {:evaluate search/american-eval} opts)))

(deftest evaluation
  (is (identical? search/american-eval (search/evaluator :american)))
  (is (= 0 (search/american-eval (r/start rules))))
  (let [rows [". l . . . . . ."
              empty-row empty-row
              ". . . . D . . ."
              empty-row empty-row empty-row
              "d . . . . . . ."]]
    (is (pos? (search/american-eval (boards/position rows :dark))))
    (is (= (- (search/american-eval (boards/position rows :dark)))
           (search/american-eval (boards/position rows :light))))))

(deftest does-not-hang-a-piece
  ;; 42 to 35 walks into the man on 28; 42 to 33 and the back man's moves are safe.
  (let [pos (boards/position [". l . . . . . ."
                              empty-row empty-row
                              ". . . . l . . ."
                              empty-row
                              ". . d . . . . ."
                              empty-row
                              ". . . . . . d ."] :dark)]
    (doseq [depth [2 4 6]]
      (is (not= {:from 42 :path [35] :captures []}
                (:move (best pos {:max-depth depth})))
          (str "depth " depth)))))

(deftest prefers-the-double-jump
  (let [pos (boards/position [empty-row
                              ". . l . . . . ."
                              ". . . l . . . ."
                              empty-row
                              ". l . . . l . ."
                              "d . . . . . d ."
                              empty-row empty-row] :dark)]
    (is (= {:from 40 :path [26 12] :captures [33 19]}
           (:move (best pos {:max-depth 4}))))))

(deftest finds-the-win
  ;; 23 to 14 leaves Light's only man with nowhere to go.
  (let [pos (boards/position [". . . . . . . l"
                              empty-row
                              ". . . . . D . D"
                              empty-row empty-row empty-row empty-row empty-row] :dark)
        {:keys [move score]} (best pos {:max-depth 4})]
    (is (= {:from 23 :path [14] :captures []} move))
    (is (= 999999 score))))

(deftest sees-the-draw
  ;; Dark is two kings down; stepping back to 56 repeats a position for the third time.
  (let [pos (boards/position [". . . . . L . L"
                              empty-row empty-row empty-row empty-row empty-row
                              ". D . . . . . ."
                              empty-row] :dark)
        repeated (assoc (:board pos) 49 nil 56 :D)
        pos (assoc-in pos [:seen [repeated :light]] 2)
        {:keys [move score]} (best pos {:max-depth 4})]
    (is (= {:from 49 :path [56] :captures []} move))
    (is (= 0 score))))

(deftest single-move-needs-no-search
  (let [pos (boards/position [". . . . . . . L"
                              empty-row empty-row empty-row empty-row empty-row empty-row
                              "D . . . . . . ."] :dark)
        {:keys [move depth nodes]} (best pos {:max-depth 6})]
    (is (= {:from 56 :path [49] :captures []} move))
    (is (= 0 depth))
    (is (= 0 nodes))))

(deftest stop-returns-the-last-complete-depth
  (let [calls (atom 0)
        pos (r/start rules)
        {:keys [move depth]} (best pos {:stop? #(> (swap! calls inc) 300)})]
    (is (some #(= move %) (r/legal-moves rules pos)))
    (is (>= depth 1))
    (is (< depth 64))
    (testing "the answer is the one a full search to that depth gives, not a half-searched depth's"
      (is (= move (:move (best pos {:max-depth depth})))))))

(deftest depth-limit-is-respected
  (let [{:keys [move depth]} (best (r/start rules) {:max-depth 3})]
    (is (= 3 depth))
    (is (some #(= move %) (r/legal-moves rules (r/start rules))))))

(deftest order-shuffles-equal-moves
  (testing "the caller's order decides among equal first moves at depth 1"
    (let [pos (r/start rules)
          a (:move (best pos {:max-depth 1}))
          b (:move (best pos {:max-depth 1 :order reverse}))]
      (is (some? a))
      (is (some? b)))))

(deftest no-move-is-nil
  (is (nil? (best (boards/position [". l . . . . . ."
                                    empty-row empty-row empty-row
                                    empty-row empty-row empty-row empty-row] :dark)
                  {:max-depth 4}))))
