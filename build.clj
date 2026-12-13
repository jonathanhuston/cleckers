(ns build
  "Packaging: `clojure -Srepro -T:build package` makes target/dist/Cleckers.app on a Mac, and
  target/dist/Cleckers with its tar.gz on Linux. Other entry points: clean, uber, icon, and release (a signed, notarised app and its zip;
  see `release`)."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.tools.build.api :as b]))

(def app-name "Cleckers")
(def version "0.1.0")
(def bundle-id "com.jonathanhuston.cleckers")
(def class-dir "target/classes")
(def jar-file "target/cleckers.jar")
(def input-dir "target/jp-input")
(def dist-dir "target/dist")
(def icon-png "package/icon-1024.png")
(def icon-file "package/Cleckers.icns")

;; A trimmed runtime instead of the whole JDK.
;;   jdeps --ignore-missing-deps --print-module-deps --multi-release 27 <the jar, unpacked,
;;   without its module-info.class files>
;; answers java.base,java.desktop,java.sql,jdk.unsupported. The only classes that want
;; java.desktop are Clojure's own Swing helpers (clojure.inspector, clojure.java.browse-ui) and
;; `bean`, none of which the app calls; Humble UI, JWM and Skija do not use it. Leaving it out
;; takes the app from 91 MB to 70. Verified by running the whole test suite, which draws
;; every screen and plays whole games, with
;;   clojure -Srepro -J--limit-modules=java.base,java.sql,jdk.unsupported -M:test
;; and by launching the bundle. jdeps cannot see classes loaded by name, so do both again
;; whenever the dependencies change.
(def modules "java.base,java.sql,jdk.unsupported")

;; The package is for the machine that builds it: an Apple-silicon Mac, or Linux on x64 or
;; arm64.
(def linux? (str/includes? (str/lower-case (System/getProperty "os.name" "")) "linux"))

;; "x64" or "arm64", as Skija, JWM and the packages' file names spell them.
(def arch
  (let [a (System/getProperty "os.arch" "")]
    (get {"amd64" "x64" "x86_64" "x64" "aarch64" "arm64"} a a)))

;; Skija's native jars: the four Humble UI depends on and the one deps.edn adds. An app
;; needs only its own.
(def skija-natives
  '[io.github.humbleui/skija-windows-x64
    io.github.humbleui/skija-linux-x64
    io.github.humbleui/skija-linux-arm64
    io.github.humbleui/skija-macos-x64
    io.github.humbleui/skija-macos-arm64])

(def skija-native (symbol "io.github.humbleui" (str "skija-" (if linux? "linux" "macos") "-" arch)))

(def other-platforms (remove #{skija-native} skija-natives))

;; JWM keeps every platform's library at the top of one jar. Apple's notary service looks
;; inside jars and wants every Mac library signed, so the ones this app cannot load stay out.
(def unused-natives
  (let [other-arch (if (= arch "arm64") "x64" "arm64")]
    (if linux?
      ["^jwm_.*\\.dll$" "^libjwm_.*\\.dylib$" (str "^libjwm_" other-arch "\\.so$")]
      ["^jwm_.*\\.dll$" "^libjwm_.*\\.so$" (str "^libjwm_" other-arch "\\.dylib$")])))

;; The project's own deps only: no user-level deps.edn, no aliases.
(defn- basis [] (b/create-basis {:project "deps.edn" :user nil}))

(defn- in-repo-root! []
  (when-not (and (.exists (io/file "build.clj")) (.exists (io/file "deps.edn")))
    (binding [*out* *err*]
      (println "Run this from the repository root (the folder holding build.clj and deps.edn)."))
    (System/exit 2)))

(defn- run-tool!
  "Print and run an external command; a non-zero exit ends the build with that code."
  [cmd]
  (println (str/join " " (map #(if (re-find #"\s" %) (pr-str %) %) cmd)))
  (let [p (-> (ProcessBuilder. ^java.util.List cmd) (.inheritIO) (.start))
        code (.waitFor p)]
    (when-not (zero? code)
      (binding [*out* *err*] (println (first cmd) "failed with exit code" code))
      (System/exit code))))

(defn clean [_]
  (in-repo-root!)
  (b/delete {:path "target"}))

(defn uber [_]
  (in-repo-root!)
  (when-not (some #{skija-native} skija-natives)
    (binding [*out* *err*]
      (println "Skija has no native library for this machine:" (System/getProperty "os.name")
               (System/getProperty "os.arch")))
    (System/exit 2))
  (let [basis (basis)]
    (b/delete {:path class-dir})
    ;; tools.build's own ignores (editor backups) plus every dot-file (.DS_Store and the like)
    (b/copy-dir {:src-dirs ["src"] :target-dir class-dir
                 :ignores [".*~$" "^#.*#$" "^\\..*"]})
    (b/compile-clj {:basis basis
                    :ns-compile ['cleckers.main]
                    :class-dir class-dir
                    :java-opts ["--enable-native-access=ALL-UNNAMED"]})
    (b/uber {:basis (update basis :libs #(apply dissoc % other-platforms))
             :class-dir class-dir
             :uber-file jar-file
             :main 'cleckers.main
             :exclude unused-natives})
    (println "built" jar-file)))

(defn icon
  "Draws package/icon-1024.png with the app's own components and makes package/Cleckers.icns
  from it."
  [_]
  (in-repo-root!)
  (run-tool! ["clojure" "-Srepro" "-M:dev" "-m" "cleckers.icon" icon-png])
  (let [iconset "target/Cleckers.iconset"]
    (b/delete {:path iconset})
    (.mkdirs (io/file iconset))
    (doseq [[size name] [[16 "16x16"] [32 "16x16@2x"] [32 "32x32"] [64 "32x32@2x"]
                         [128 "128x128"] [256 "128x128@2x"] [256 "256x256"]
                         [512 "256x256@2x"] [512 "512x512"] [1024 "512x512@2x"]]]
      (run-tool! ["sips" "-z" (str size) (str size) icon-png
                  "--out" (str iconset "/icon_" name ".png")]))
    (run-tool! ["iconutil" "-c" "icns" iconset "-o" icon-file])
    (println "built" icon-file)))

(defn- sign-natives-in-jar!
  "Sign the native libraries inside the uberjar with `identity`. Apple's notary service looks
  inside jars, and rejects an app whose jar holds unsigned libraries (Skija's and JWM's)."
  [identity]
  (let [dir "target/natives"]
    (b/delete {:path dir})
    (run-tool! ["unzip" "-q" "-o" jar-file "*.dylib" "-d" dir])
    (let [libs (->> (file-seq (io/file dir))
                    (filter #(str/ends-with? (.getName ^java.io.File %) ".dylib")))]
      (doseq [^java.io.File lib libs]
        (run-tool! ["codesign" "--force" "--timestamp" "--options" "runtime"
                    "--sign" identity (str lib)]))
      (run-tool! ["jar" "--update" "--file" jar-file "-C" dir "."])
      (println "signed" (count libs) "native libraries inside" jar-file))))

;; package/resources/Info.plist is jpackage's own app plist template with two changes: the
;; NSMicrophoneUsageDescription entry is removed (a board game never records), and the minimum
;; system is 11.0, the first macOS on Apple silicon.
(defn- package-mac
  "Build target/dist/Cleckers.app. With `:identity` (a \"Developer ID Application: Name (TEAM)\"
  certificate in the keychain) the app and the native libraries in its jar are signed with it,
  with the hardened runtime, ready for notarisation; without it the app is ad-hoc signed, which
  is enough to run it on the Mac that built it."
  [{:keys [identity]}]
  (clean nil)
  (uber nil)
  (when identity (sign-natives-in-jar! identity))
  (when-not (.exists (io/file icon-file)) (icon nil))
  (b/delete {:path input-dir})
  (b/copy-file {:src jar-file :target (str input-dir "/cleckers.jar")})
  (b/delete {:path (str dist-dir "/" app-name ".app")})
  (run-tool!
   (into ["jpackage" "--type" "app-image"
          "--name" app-name
          "--app-version" version
          "--mac-package-identifier" bundle-id
          "--copyright" "© 2026 Jonathan Huston"
          "--icon" icon-file
          "--input" input-dir
          "--main-jar" "cleckers.jar"
          "--main-class" "cleckers.main"
          "--mac-app-category" "board-games"
          "--java-options" "--enable-native-access=ALL-UNNAMED"
          "--resource-dir" "package/resources"
          "--add-modules" modules
          "--dest" dist-dir]
         (when identity ["--mac-sign" "--mac-app-image-sign-identity" identity
                         "--mac-entitlements" "package/entitlements.plist"])))
  (let [app (io/file dist-dir (str app-name ".app"))]
    ;; jpackage creates the bundle folder and then fills its subfolders, so the folder's own
    ;; modification date stays at the moment it was empty. Finder caches a folder's size against
    ;; that date and can go on showing "Zero bytes" for good; a fresh date makes it measure again.
    (.setLastModified app (System/currentTimeMillis))
    ;; The finished bundle's signature must verify, or macOS on another Mac may call the app damaged.
    (run-tool! ["codesign" "--verify" "--deep" "--strict" (str app)])
    (println "built" (str app))
    app))

(defn- drop-missing-includes!
  "Removes from a java.security file each `include` of a file that is not beside it. Fedora's
  JDK adds one for its system-wide crypto policies, under conf/security/redhat; jlink copies
  the line and not the folder, and the runtime then throws the first time anything asks for
  a security property (Clojure does, for a random UUID). Without the line the file is the
  JDK's own."
  [^java.io.File file]
  (let [lines (str/split-lines (slurp file))
        missing? (fn [line]
                   (when-let [[_ target] (re-matches #"include\s+(\S+)" line)]
                     (or (str/includes? target "${")
                         (not (.exists (io/file (.getParentFile file) target))))))
        kept (remove missing? lines)]
    (when (not= (count kept) (count lines))
      (spit file (str (str/join "\n" kept) "\n"))
      (println "dropped" (- (count lines) (count kept)) "include(s) of missing files from" (str file)))))

(defn- package-linux
  "Build target/dist/Cleckers, a folder holding bin/Cleckers, its own trimmed Java and
  install.sh (see package/linux/), and target/dist/Cleckers-<version>-linux-<x64 or arm64>.tar.gz
  of it. Nothing is signed: Linux does not ask."
  []
  (clean nil)
  (uber nil)
  (b/delete {:path input-dir})
  (b/copy-file {:src jar-file :target (str input-dir "/cleckers.jar")})
  (run-tool!
   ["jpackage" "--type" "app-image"
    "--name" app-name
    "--app-version" version
    "--copyright" "© 2026 Jonathan Huston"
    "--icon" icon-png
    "--input" input-dir
    "--main-jar" "cleckers.jar"
    "--main-class" "cleckers.main"
    "--java-options" "--enable-native-access=ALL-UNNAMED"
    "--add-modules" modules
    ;; jpackage's own jlink options, plus one. A distribution's JDK (Fedora's) has no jmods
    ;; folder, so jlink links from the running JDK, and refuses when the distribution has
    ;; edited a file in it (conf/security/java.security) unless told that is all right.
    "--jlink-options" (str "--strip-native-commands --strip-debug --no-man-pages"
                           " --no-header-files --ignore-modified-runtime")
    "--dest" dist-dir])
  (let [app (io/file dist-dir app-name)
        tar (io/file dist-dir (str app-name "-" version "-linux-" arch ".tar.gz"))]
    (drop-missing-includes! (io/file app "lib/runtime/conf/security/java.security"))
    ;; install.sh copies the folder into the user's home and writes the desktop entry from
    ;; the template, which needs the folder's final path.
    (doseq [name ["install.sh" "cleckers.desktop"]]
      (b/copy-file {:src (str "package/linux/" name) :target (str (io/file app name))}))
    (.setExecutable (io/file app "install.sh") true false)
    (run-tool! ["tar" "-czf" (str tar) "-C" dist-dir app-name])
    (println "built" (str app) "and" (str tar))
    app))

(defn package
  "Build the app for the machine this runs on: target/dist/Cleckers.app on a Mac (see
  `package-mac` for `:identity`), target/dist/Cleckers and its tar.gz on Linux."
  [opts]
  (if linux? (package-linux) (package-mac opts)))

(defn- tool-output
  "Run a command, echo what it prints, and return [exit-code output]."
  [cmd]
  (println (str/join " " (map #(if (re-find #"\s" %) (pr-str %) %) cmd)))
  (let [p (-> (ProcessBuilder. ^java.util.List cmd) (.redirectErrorStream true) (.start))
        out (slurp (.getInputStream p))
        code (.waitFor p)]
    (print out) (flush)
    [code out]))

(defn- zip-app! [app zip]
  (b/delete {:path (str zip)})
  ;; ditto keeps the bundle's symbolic links and signature intact; plain zip does not
  (run-tool! ["ditto" "-c" "-k" "--keepParent" (str app) (str zip)]))

(defn release
  "A signed, notarised app and the zip to publish:
     clojure -Srepro -T:build release :identity '\"Developer ID Application: Name (TEAM)\"' :notary-profile '\"profile\"'
  `:identity` is a Developer ID Application certificate in the keychain. `:notary-profile` names
  credentials stored once with `xcrun notarytool store-credentials <profile>`. The app is signed
  (see `package`), sent to Apple's notary service, and has the resulting ticket stapled to it, so
  that it opens on other Macs without a warning. Leaves target/dist/Cleckers.app and
  target/dist/Cleckers-<version>-mac-arm64.zip."
  [{:keys [identity notary-profile] :as opts}]
  (when-not (and identity notary-profile)
    (binding [*out* *err*] (println "release needs :identity and :notary-profile (see its docstring)"))
    (System/exit 2))
  (when linux?
    (binding [*out* *err*] (println "release signs and notarises for the Mac; on Linux, use package"))
    (System/exit 2))
  (let [app (package-mac opts)
        zip (io/file dist-dir (str app-name "-" version "-mac-arm64.zip"))]
    (zip-app! app zip)
    (let [[code out] (tool-output ["xcrun" "notarytool" "submit" (str zip)
                                   "--keychain-profile" notary-profile "--wait"])
          id (second (re-find #"(?m)^\s*id: (\S+)" out))]
      (when-not (and (zero? code) (re-find #"(?m)^\s*status: Accepted" out))
        ;; the service's log names each file it objected to
        (when id (tool-output ["xcrun" "notarytool" "log" id "--keychain-profile" notary-profile]))
        (binding [*out* *err*] (println "notarisation was not accepted"))
        (System/exit 1)))
    (run-tool! ["xcrun" "stapler" "staple" (str app)])
    ;; the zip must hold the stapled app, so make it again
    (zip-app! app zip)
    ;; Gatekeeper's own verdict on the finished app: exits non-zero unless it would be allowed to run
    (run-tool! ["spctl" "--assess" "--type" "execute" "-vv" (str app)])
    (println "release ready:" (str zip))))
