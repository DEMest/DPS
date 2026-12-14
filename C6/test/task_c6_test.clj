(ns task-c6-test
  (:require [clojure.test :refer [deftest is]]
            [task-c6 :refer [book-tickets empty-map route simulate]]))

(deftest same-city
  (is (= {:path '() :price 0} (book-tickets empty-map "A" "A"))))

(deftest cheapest-available-path
  (let [starts (atom 0)
        routes (-> empty-map
                   (assoc :starts starts)
                   (route "A" "C" 50 1)
                   (route "A" "B" 10 3)
                   (route "B" "A" 5 1)
                   (route "B" "C" 20 1))]
    (is (= {:path '("B" "C") :price 30} (book-tickets routes "A" "C")))
    (is (= {:path '("C") :price 50} (book-tickets routes "A" "C")))
    (is (:error (book-tickets routes "A" "C")))
    (is (= 3 @starts))
    (is (= 2 @(get-in routes [:forward "A" "B" :tickets])))
    (is (= 1 @(get-in routes [:backward "A" "B" :tickets])))))

(deftest concurrent-bookings
  (let [routes (-> empty-map
                   (route "A" "B" 10 8)
                   (route "B" "C" 20 1))
        start (promise)
        workers (vec (repeatedly 8 #(future @start (book-tickets routes "A" "C"))))]
    (deliver start true)
    (let [results (mapv #(deref % 5000 nil) workers)]
      (is (= 1 (count (filter :path results))))
      (is (= 7 (count (filter :error results))))
      (is (= 7 @(get-in routes [:forward "A" "B" :tickets])))
      (is (zero? @(get-in routes [:forward "B" "C" :tickets]))))))

(deftest independent-runs
  (dotimes [_ 2]
    (let [{:keys [bookings starts restarts]} (simulate [[0 0] [0 0] [0 0]])
          [a b c] (map count bookings)]
      (is (= 7 (+ a b)))
      (is (= 5 (+ a c)))
      (is (nat-int? restarts))
      (is (= starts (+ a b c 3 restarts))))))
