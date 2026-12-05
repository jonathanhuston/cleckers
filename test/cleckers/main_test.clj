(ns cleckers.main-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [cleckers.logic :as logic]
            [cleckers.main :as main]
            [cleckers.rules :as r]
            [cleckers.search :as search]
            [cleckers.view :as view])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(defn- temp-dir []
  (.toFile (Files/createTempDirectory "cleckers-test" (make-array FileAttribute 0))))

(deftest prefs-file-location
  (is (= "prefs.edn" (.getName (main/prefs-file))))
  (is (re-find #"(?i)cleckers" (str (main/prefs-file)))))

(deftest prefs-round-trip
  (let [file (io/file (temp-dir) "nested" "prefs.edn")
        prefs {:players {:dark :computer :light :human} :level 5 :show-moves? false}]
    (main/save-prefs! file prefs)
    (is (= prefs (main/load-prefs file)))))

(deftest bad-prefs-files-load-as-defaults
  (let [dir (temp-dir)]
    (testing "missing"
      (is (= logic/default-prefs (main/load-prefs (io/file dir "none.edn")))))
    (doseq [[label content] [["empty" ""]
                             ["not EDN" "{:level 3"]
                             ["not a map" "[1 2 3]"]
                             ["unknown values" "{:level 99 :players :nobody :show-moves? 7}"]
                             ["a reader tag" "#=(java.lang.System/exit 1)"]]]
      (testing label
        (let [file (io/file dir "prefs.edn")]
          (spit file content)
          (is (= logic/default-prefs (main/load-prefs file))))))
    (testing "the next save overwrites a bad file"
      (let [file (io/file dir "prefs.edn")]
        (spit file "{:level 3")
        (main/save-prefs! file (assoc logic/default-prefs :level 4))
        (is (= 4 (:level (main/load-prefs file))))))))

(deftest find-move
  (let [pos (r/start r/american)
        request {:rules-id :american :pos pos :max-depth 2}
        legal (set (r/legal-moves r/american pos))]
    (testing "the search's move"
      (is (contains? legal (main/find-move request (constantly false)))))
    (testing "a search that throws still gives a legal move, so the game goes on"
      (with-redefs [search/best-move (fn [& _] (throw (ex-info "boom" {})))]
        (binding [*err* (java.io.StringWriter.)]
          (is (contains? legal (main/find-move request (constantly false)))))))))

(deftest the-zoom-fits-the-design-in-the-window
  (testing "pixels per point, from whichever side is tighter"
    (is (= 1.0 (main/zoom 720 860)))
    (is (= 2.0 (main/zoom 1440 3000)))
    (is (= 0.5 (main/zoom 2000 430))))
  (testing "no zoom for a window with no size yet"
    (is (nil? (main/zoom 0 0)))
    (is (nil? (main/zoom 720 0)))))

(deftest the-opening-window-fits-the-screen
  (testing "the design's size when the screen has room"
    (is (= [720 860] (main/opening-size 2.0 3456 2234))))
  (testing "smaller, in the same proportions, when it has not"
    (let [[w h] (main/opening-size 3.75 4608 2592)]
      (is (<= (* 3.75 h) (* 0.85 2592)))
      (is (< (abs (- (/ w h) (/ 720 860.0))) 0.01))
      (is (> h 500)))))

(deftest the-zoom-wraps-the-view-only-when-there-is-one
  (let [[state _] (logic/init (logic/clean-prefs nil))]
    (testing "none, as on the Mac: the view itself"
      (is (= view/screen (first (main/root state nil)))))
    (testing "one: the view inside a scale, rebuilt when the scale changes"
      (let [el (main/root state 1.5)]
        (is (= {:scale 1.5} (second el)))
        (is (= 1.5 (:key (meta el))))
        (is (= view/screen (first (nth el 2))))))))
