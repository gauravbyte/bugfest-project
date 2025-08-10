package com.bugfest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;

/**
 * InventoryPlayground
 * LLD-ish inventory service with intentionally buggy code paths for debugging practice.
 *
 * How to run:
 *   javac InventoryPlayground.java
 *   java InventoryPlayground list
 *   java InventoryPlayground scenario-basic
 *   java InventoryPlayground scenario-concurrency
 *   java InventoryPlayground scenario-reservation
 *   java InventoryPlayground scenario-order
 *   java InventoryPlayground scenario-collections
 */
public class InventoryPlayground {

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || "list".equalsIgnoreCase(args[0])) {
            System.out.println("""
                Scenarios:
                  list
                  scenario-basic           -> basic add/find stock, price math, equals/hash debug
                  scenario-concurrency     -> race conditions on stock updates
                  scenario-reservation     -> reserve->expire/cancel bugs
                  scenario-order           -> order create/fulfill/cancel edge cases
                  scenario-collections     -> iterator remove, string compare, off-by-one bugs
                """);
            return;
        }
        switch (args[0]) {
            case "scenario-basic" -> scenarioBasic();
            case "scenario-concurrency" -> scenarioConcurrency();
            case "scenario-reservation" -> scenarioReservation();
            case "scenario-order" -> scenarioOrder();
            case "scenario-collections" -> scenarioCollections();
            default -> System.out.println("Unknown. Try: java InventoryPlayground list");
        }
    }

    /* =========================
       DOMAIN & REPOSITORIES
       ========================= */

    // ProductId equality bug injected (BUG-1)
    static final class ProductId {
        final String sku;
        ProductId(String sku) { this.sku = sku; }
        @Override public boolean equals(Object o) {
            // BUG-1: uses '==' for String (reference equality)
            if (this == o) return true;
            if (!(o instanceof ProductId p)) return false;
            return sku == p.sku; // <- BUG: should use Objects.equals(sku, p.sku)
        }
        @Override public int hashCode() {
            // BUG-2: bad hash (constant)
           // return 42; // <- leads to massive hash collisions
            return Objects.hash(sku);
        }
        @Override public String toString() { return sku; }
    }

    static final class Product {
        final ProductId id;
        final String name;
        final BigDecimal unitPrice; // currency
        Product(ProductId id, String name, BigDecimal price) {
            this.id = id; this.name = name; this.unitPrice = price;
        }
        @Override public String toString() { return name + "@" + unitPrice + " (" + id + ")"; }
    }

    // Reservation represents a hold on stock
    static final class Reservation {
        final UUID id = UUID.randomUUID();
        final ProductId productId;
        final int qty;
        final Instant createdAt = Instant.now();
        boolean active = true;
        Reservation(ProductId pid, int qty) { this.productId = pid; this.qty = qty; }
        @Override public String toString() { return "Res{" + id + "," + productId + ",qty=" + qty + ",active=" + active + "}"; }
    }

    static final class Order {
        final UUID id = UUID.randomUUID();
        final Map<ProductId, Integer> lines = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        String status = "CREATED";
        @Override public String toString() { return "Order{" + id + "," + status + ",total=" + total + ",lines=" + lines + "}"; }
    }

    interface ProductRepo {
        void save(Product p);
        Optional<Product> findById(ProductId id);
        Collection<Product> findAll();
    }

    interface StockRepo {
        void add(ProductId id, int delta);          // + or - stock
        int available(ProductId id);
    }

    interface ReservationRepo {
        void save(Reservation r);
        Optional<Reservation> find(UUID id);
        List<Reservation> findActiveByProduct(ProductId id);
        void delete(UUID id);
    }

    // In-memory repos

    static final class InMemoryProductRepo implements ProductRepo {
        private final Map<ProductId, Product> map = new HashMap<>();
        public void save(Product p) { map.put(p.id, p); }
        public Optional<Product> findById(ProductId id) { return Optional.ofNullable(map.get(id)); }
        public Collection<Product> findAll() { return map.values(); }
    }

    static final class InMemoryStockRepo implements StockRepo {
        // BUG-3: HashMap not thread-safe
        private final Map<ProductId, Integer> stock = new HashMap<>();
        public void add(ProductId id, int delta) {
            // BUG-4: no validation for negative stock
            stock.put(id, stock.getOrDefault(id, 0) + delta);
        }
        public int available(ProductId id) { return stock.getOrDefault(id, 0); }
    }

    static final class InMemoryReservationRepo implements ReservationRepo {
        private final Map<UUID, Reservation> map = new HashMap<>();
        public void save(Reservation r) { map.put(r.id, r); }
        public Optional<Reservation> find(UUID id) { return Optional.ofNullable(map.get(id)); }
        public List<Reservation> findActiveByProduct(ProductId id) {
            List<Reservation> out = new ArrayList<>();
            for (Reservation r : map.values()) if (r.active && r.productId.equals(id)) out.add(r);
            return out;
        }
        public void delete(UUID id) { map.remove(id); }
    }

    /* =========================
       SERVICES
       ========================= */

    static final class InventoryService {
        private final ProductRepo products;
        private final StockRepo stock;
        private final ReservationRepo reservations;

        InventoryService(ProductRepo p, StockRepo s, ReservationRepo r) {
            this.products = p; this.stock = s; this.reservations = r;
        }

        public void addProduct(Product p) { products.save(p); }

        public void addStock(ProductId id, int qty) {
            if (qty == 0) return;
            stock.add(id, qty);
        }

        public int available(ProductId id) {
            int gross = stock.available(id);
            int held = reservations.findActiveByProduct(id).stream().mapToInt(res -> res.qty).sum();
            return gross - held;
        }

        public Reservation reserve(ProductId id, int qty) {
            if (qty <= 0) throw new IllegalArgumentException("qty <= 0");
            if (available(id) < qty) throw new IllegalStateException("insufficient stock for " + id);
            Reservation r = new Reservation(id, qty);
            reservations.save(r);
            // BUG-5: reservation saved but not linked to stock movement (no hold bucket)
            return r;
        }

        public void cancelReservation(UUID resId) {
            reservations.find(resId).ifPresent(r -> {
                // BUG-6: flips flag but doesn’t remove; available() still subtracts active only (OK),
                // but cleanup may leak memory; also no audit.
                r.active = false;
            });
        }

        public Order createOrder(Map<ProductId,Integer> lines) {
            Order o = new Order();
            // BUG-7: price rounding using double conversions (precision loss)
            double total = 0.0;
            for (var e : lines.entrySet()) {
                Product p = products.findById(e.getKey())
                        .orElseThrow(() -> new NoSuchElementException("no product " + e.getKey()));
                int q = e.getValue();
                if (available(p.id) < q) throw new IllegalStateException("insufficient stock for " + p.id);
                stock.add(p.id, -q);
                o.lines.put(p.id, q);
                total += p.unitPrice.doubleValue() * q; // <- BUG: monetary calc in double
            }
            o.total = new BigDecimal(total).setScale(2, RoundingMode.HALF_UP);
            return o;
        }
    }

    /* =========================
       SCENARIOS
       ========================= */

    static void scenarioBasic() {
        System.out.println("=== scenario-basic ===");
        var prodRepo = new InMemoryProductRepo();
        var stockRepo = new InMemoryStockRepo();
        var resRepo = new InMemoryReservationRepo();
        var inv = new InventoryService(prodRepo, stockRepo, resRepo);

        var pidA = new ProductId(new String("SKU-001")); // forces distinct String refs
        var pidB = new ProductId(new String("SKU-001"));
        inv.addProduct(new Product(pidA, "Widget A", new BigDecimal("19.99")));
        inv.addProduct(new Product(pidB, "Widget A Copy", new BigDecimal("19.99")));

        inv.addStock(pidA, 10);
        System.out.println("available(A)=" + inv.available(pidA)); // expect 10
        System.out.println("available(B)=" + inv.available(pidB)); // should be same key!

        // Hints:
        // BUG-1/2 cause pidA != pidB in maps (== string ref compare + constant hash).
        // Fix equals/hashCode in ProductId.

        // Price math check
        Map<ProductId,Integer> order = Map.of(pidA, 3);
        Order o = inv.createOrder(order);
        System.out.println("order total=" + o.total + " (expect 59.97)");
        // Hints:
        // BUG-7 double-based money -> rounding drift. Use BigDecimal multiply/sum only.
    }

    static void scenarioConcurrency() throws InterruptedException {
        System.out.println("=== scenario-concurrency ===");
        var prodRepo = new InMemoryProductRepo();
        var stockRepo = new InMemoryStockRepo(); // BUG-3 HashMap not thread-safe
        var resRepo = new InMemoryReservationRepo();
        var inv = new InventoryService(prodRepo, stockRepo, resRepo);

        var pid = new ProductId("SKU-RACE");
        inv.addProduct(new Product(pid, "RaceThing", new BigDecimal("1.00")));

        int threads = 8, iters = 50_000;
        CountDownLatch gate = new CountDownLatch(1);
        List<Thread> list = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            Thread th = new Thread(() -> {
                try { gate.await(); } catch (InterruptedException ignored) {}
                for (int i = 0; i < iters; i++) {
                    // Non-atomic read-modify-write on HashMap value path
                    stockRepo.add(pid, 1);
                }
            });
            list.add(th);
            th.start();
        }
        gate.countDown();
        for (Thread th : list) th.join();

        int expected = threads * iters;
        int actual = inv.available(pid);
        System.out.println("stock expected=" + expected + " actual=" + actual);
        // Hints:
        // BUG-3: InMemoryStockRepo should use ConcurrentHashMap and atomic updates,
        // or synchronize add(); also validate preventing negative totals.
    }

    static void scenarioReservation() {
        System.out.println("=== scenario-reservation ===");
        var prodRepo = new InMemoryProductRepo();
        var stockRepo = new InMemoryStockRepo();
        var resRepo = new InMemoryReservationRepo();
        var inv = new InventoryService(prodRepo, stockRepo, resRepo);

        var pid = new ProductId("SKU-RES");
        inv.addProduct(new Product(pid, "Reservable", new BigDecimal("5.00")));
        inv.addStock(pid, 5);

        Reservation r1 = inv.reserve(pid, 3);
        System.out.println("avail after r1= " + inv.available(pid) + " (expect 2)");

        inv.cancelReservation(r1.id);
        System.out.println("avail after cancel= " + inv.available(pid) + " (expect 5)");
        // Hints:
        // This prints 5 (OK) now, but we’re leaking inactive reservations (BUG-6).
        // Also BUG-5: no dedicated “held” accounting; in real systems, decrement gross on reserve
        // and increment back on cancel/expire.
    }

    static void scenarioOrder() {
        System.out.println("=== scenario-order ===");
        var prodRepo = new InMemoryProductRepo();
        var stockRepo = new InMemoryStockRepo();
        var resRepo = new InMemoryReservationRepo();
        var inv = new InventoryService(prodRepo, stockRepo, resRepo);

        var pid = new ProductId("SKU-ORD");
        inv.addProduct(new Product(pid, "Gadget", new BigDecimal("10.00")));
        inv.addStock(pid, 2);

        // Try to over-sell via two small orders
        Order o1 = inv.createOrder(Map.of(pid, 1));
        System.out.println("o1=" + o1);

        try {
            Order o2 = inv.createOrder(Map.of(pid, 2)); // should fail (only 1 left)
            System.out.println("o2=" + o2);
        } catch (Exception e) {
            System.out.println("expected failure: " + e.getMessage());
        }
        // Hints:
        // After fixing ProductId equality, ensure available() considers reservations & stock correctly.
    }

    static void scenarioCollections() {
        System.out.println("=== scenario-collections ===");

        // Off-by-one (<= instead of <)
        List<Integer> xs = new ArrayList<>(List.of(1,2,3));
        try {
            for (int i = 0; i <= xs.size(); i++) { // BUG-8
                System.out.println(xs.get(i));
            }
        } catch (Exception e) {
            System.out.println("off-by-one hit: " + e);
        }

        // Iterator remove incorrectly
        List<String> names = new ArrayList<>(List.of("a","b","c"));
        try {
            for (String n : names) {
                if (n.equals("b")) names.remove(n); // BUG-9 ConcurrentModificationException
            }
        } catch (Exception e) {
            System.out.println("iterator-remove bug: " + e);
        }

        // String compare with ==
        String m1 = new String("debug");
        String m2 = new String("debug");
        if (m1 == m2) { // BUG-10
            System.out.println("debug on (but this won’t print)");
        } else {
            System.out.println("string '==' bug: m1!=m2 by reference");
        }
    }

    /* =========================
       SUGGESTED FIXES (for you to implement)
       =========================
       - ProductId.equals/hashCode: use Objects.equals and a real hash.
       - InMemoryStockRepo:
           * use ConcurrentHashMap<ProductId, Integer> stock
           * add(): atomic loop (compute) and guard against negative totals
             stock.compute(id, (k, v) -> (v==null?0:v) + delta)
             then if result < 0 -> throw / revert
       - InventoryService.createOrder: compute total using BigDecimal only
             total = total.add(p.unitPrice.multiply(BigDecimal.valueOf(q)));
             o.total = total.setScale(2, RoundingMode.HALF_UP);
       - Reservations:
           * when reserving: move stock from available to held (decrement gross),
             on cancel: release back (increment gross), and mark inactive.
           * periodically purge inactive reservations.
       - Collections scenario:
           * for-loop condition i < xs.size()
           * use Iterator<String> it = names.iterator(); while(it.hasNext()) { if (...) it.remove(); }
           * compare strings via "debug".equals(mode)
     */

    /* =========================
       OPTIONAL: Correct versions (reference — comment out bugs above if you want to compare)
       ========================= */

    // Example thread-safe stock repo (reference)
    static final class ConcurrentStockRepo implements StockRepo {
        private final ConcurrentHashMap<ProductId, Integer> stock = new ConcurrentHashMap<>();
        public void add(ProductId id, int delta) {
            stock.compute(id, (k, v) -> (v == null ? 0 : v) + delta);
            int now = stock.getOrDefault(id, 0);
            if (now < 0) { // roll back and complain
                stock.compute(id, (k, v) -> (v == null ? 0 : v) - delta);
                throw new IllegalStateException("negative stock for " + id);
            }
        }
        public int available(ProductId id) { return stock.getOrDefault(id, 0); }
    }
}