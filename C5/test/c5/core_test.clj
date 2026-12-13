(ns c5.core-test
  (:require [clojure.test :refer [deftest is]]
            [c5.core :as c5]))

(deftest fork-usage
  (doseq [n [2 4 5]]
    (let [result (future (c5/simulate n 0 1 20))
          {:keys [uses restarts time-ms]} (deref result 5000 nil)]
      (is (= (repeat n 40) uses))
      (is (nat-int? restarts))
      (is (and (number? time-ms) (pos? time-ms))))))

(deftest busy-fork
  (let [[a b c] (repeatedly 3 #(ref {:busy nil :uses 0}))
        done (promise)
        restarts (atom 0)]
    (is (nil? (#'c5/try-take! [a b] done restarts)))
    (is (= done (#'c5/try-take! [c b] (promise) restarts)))
    (is (nil? (:busy @c)))
    (is (zero? @restarts))))

(deftest transaction-restart
  (let [counter (ref 0)
        restarts (atom 0)
        read-counter (promise)
        proceed (promise)
        worker (future
                 (#'c5/transact restarts
                   (fn []
                     (let [value @counter]
                       (deliver read-counter true)
                       (deref proceed 5000 nil)
                       (ref-set counter (inc value))))))]
    (is (deref read-counter 5000 false))
    (dosync (alter counter inc))
    (deliver proceed true)
    (is (= 2 (deref worker 5000 nil)))
    (is (= 1 @restarts))))

(deftest livelock
  (doseq [n [4 5]]
    (is (= (repeat n 0) (:uses (c5/simulate n 0 1 20 true))))))

(deftest invalid-parameters
  (doseq [args [[1 0 0 1] [2 -1 0 1] [2 0 -1 1] [2 0 0 -1]]]
    (is (thrown? IllegalArgumentException (apply c5/simulate args)))))
