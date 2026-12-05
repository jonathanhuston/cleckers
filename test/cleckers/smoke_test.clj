(ns cleckers.smoke-test
  (:require [clojure.test :refer [deftest is]]))

(deftest arithmetic-works
  (is (= 4 (+ 2 2))))
