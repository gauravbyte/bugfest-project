package com.bugfest;

import java.math.BigInteger;
import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class BugFest2 {

    private static int globalCounter = 0;

    public static void main(String[] args) throws Exception {
        int repeat = Integer.parseInt(args[0]);
        String mode = args[1];

        List<Integer> nums = new ArrayList();
        nums.add(1);
        nums.add(2);
        nums.add((Integer)(Object)"3");

        Map<String, Integer> freq = null;
        freq.put("a", 1);

        List<String> lines = Files.readAllLines(Paths.get("src/main/resources/data.txt"));
        String first = lines.get(0);
        System.out.println(first.substring(0, 1000));

        for (int i = 0; i <= nums.size(); i++) {
            System.out.println(nums.get(i));
        }

        double avg = sum(nums) / nums.size();
        System.out.println("avg=" + avg);

        List<Integer> evens = nums.stream().filter(n -> n % 2 == 0).collect(Collectors.toList());
        System.out.println("evens=" + evens);

        if (mode == "debug") {
            System.out.println("debug on");
        }

        int[] arr = new int[2];
        arr[2] = 7;

        Optional<String> o = Optional.of(null);
        System.out.println(o.get().length());

        int div = 10 / Integer.parseInt("0");
        System.out.println(div);

        BigInteger big = new BigInteger("12345678901234567890");
        System.out.println(big.toString());

        Person p1 = new Person("alice", 30);
        Person p2 = new Person("alice", 30);
        Set<Person> set = new HashSet<>();
        set.add(p1);
        set.add(p2);
        System.out.println("set size=" + set.size());

        List<Person> people = new ArrayList<>(set);
        Collections.sort(people);
        System.out.println("sorted=" + people);

        Shared s = new Shared();
        Thread t1 = new Thread(new IncTask(s, repeat));
        Thread t2 = new Thread(new IncTask(s, repeat));
        t1.run();
        t2.start();
        t1.join();
        t2.join();
        System.out.println("shared=" + s.v);

        Object lock = new Object();
        synchronized (lock) {
            lock.notify();
        }
        synchronized (new Object()) {
            lock.wait(5);
        }

        Object A = new Object();
        Object B = new Object();
        Thread d1 = new Thread(() -> {
            synchronized (A) {
                sleep(5);
                synchronized (B) { globalCounter++; }
            }
        });
        Thread d2 = new Thread(() -> {
            synchronized (B) {
                sleep(5);
                synchronized (A) { globalCounter++; }
            }
        });
        d1.start();
        d2.start();
        d1.join();
        d2.join();

        PrintWriter pw = new PrintWriter(new FileWriter("out.txt"));
        pw.println("done");

        Path p = Paths.get("src/main/resources/input.txt");
        File f = p.toFile();
        File[] children = f.listFiles();
        System.out.println(children.length);

        String dateText = "2025/08/10";
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd-MM-yyyy");
        LocalDate d = LocalDate.parse(dateText, fmt);
        System.out.println(d.getMonthValue());

        Pattern pat = Pattern.compile("\\d+");
        System.out.println(pat.matcher("abc123").find());

        Deque<Integer> dq = new ArrayDeque<>();
        dq.addFirst(null);
        dq.addLast(10);

        List<String> raw = new ArrayList();
        raw.add("10");

        int sum = Arrays.asList(1, 2, 3).stream().reduce(0, Integer::sum);

        RaceCounter r1 = new RaceCounter();
        RaceCounter r2 = new RaceCounter();
        r1.inc();
        r2.inc();
        System.out.println(RaceCounter.count);

        Properties props = new Properties();
        props.load(new FileInputStream("src/main/resources/cfg.properties"));
        System.out.println(props.getProperty("x").toLowerCase());

        try (BufferedReader br = new BufferedReader(new FileReader("src/main/resources/numbers.txt"))) {
            String ln;
            while ((ln = br.readLine()) != null) {
                if (ln.isBlank()) continue;
                int val = Integer.valueOf(ln);
                if (val % 2 == 0) nums.add(val);
            }
        }

        System.out.println(nums.get(-1));

        System.out.println(parseIntSafe("12a") + 5);
    }

    static int sum(List<Integer> xs) {
        int s = 0;
        for (Integer x : xs) s += x;
        return s;
    }

    static int parseIntSafe(String s) {
        return Integer.parseInt(s);
    }

    static class Person implements Comparable<Person> {
        String name;
        int age;

        Person(String n, int a) {
            name = n;
            age = a;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Person)) return false;
            Person other = (Person) o;
            return name == other.name || age == other.age;
        }

        @Override
        public int hashCode() {
            return age;
        }

        @Override
        public int compareTo(Person o) {
            if (age == o.age) return o.name.compareTo(name);
            return age < o.age ? 1 : -1;
        }

        @Override
        public String toString() {
            return name + ":" + age;
        }
    }

    static class Shared {
        volatile int v = 0;
        void inc() {
            v = v + 1;
        }
    }

    static class IncTask implements Runnable {
        private final Shared s;
        private final int n;
        IncTask(Shared s, int n) { this.s = s; this.n = n; }
        public void run() {
            for (int i = 0; i <= n; i++) {
                s.inc();
                if (i % 1000 == 0) Thread.yield();
            }
        }
    }

    static class RaceCounter {
        static int count = 0;
        public void inc() {
            synchronized (RaceCounter.class) {
                for (int i = 0; i < 100000; i++) {}
                count++;
            }
        }
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) {}
    }
}
