(ns cleckers.icon
  "The app icon, drawn with the app's own components:

    clojure -Srepro -M:dev -m cleckers.icon     writes package/icon-1024.png

  `clojure -Srepro -T:build icon` runs this and turns the PNG into
  package/Cleckers.icns. A Dark king on four squares of the board, in the
  rounded square macOS icons use, with the usual clear margin."
  (:require [cleckers.harness :as harness]
            [cleckers.view :as view]
            [io.github.humbleui.ui :as ui]))

(def ^:private points 128)
(def ^:private margin 12.5)
(def ^:private side (- points (* 2 margin)))

(defn- icon []
  [ui/padding {:padding margin}
   [ui/size {:width side :height side}
    [ui/clip {:radius 23}
     [ui/stack
      [ui/grid {:cols [{:stretch 1} {:stretch 1}] :rows [{:stretch 1} {:stretch 1}]}
       (for [colour [view/gold view/play-square view/play-square view/gold]]
         [ui/rect {:paint {:fill colour}} [ui/gap]])]
      [view/piece-view :D 1]]]]])

(defn -main [& [path]]
  (let [path (or path "package/icon-1024.png")]
    (harness/render-element! path [icon] points points 8.0)
    (println "wrote" path)
    (shutdown-agents)))
