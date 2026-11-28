package io.github.itskorvael.geoeconomy.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Thin SQLite wrapper. Services keep their state in memory and read it all
 * once at startup; every later change is written behind on a single worker
 * thread so the server thread never waits on disk.
 */
public final class Storage implements AutoCloseable {

    @FunctionalInterface
    public interface Mapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private final Connection connection;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "GeoEconomy-storage");
        thread.setDaemon(true);
        return thread;
    });
    private final Logger logger;

    public Storage(String jdbcUrl, Logger logger) throws SQLException {
        this.logger = logger;
        this.connection = DriverManager.getConnection(jdbcUrl);
    }

    public void initialize() throws SQLException {
        synchronized (connection) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode=WAL");
                statement.execute("PRAGMA synchronous=NORMAL");
                dropVersionOneTables(statement);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS accounts (
                            player TEXT PRIMARY KEY,
                            created_at INTEGER NOT NULL)""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS balances (
                            player TEXT NOT NULL,
                            currency TEXT NOT NULL,
                            amount INTEGER NOT NULL,
                            PRIMARY KEY (player, currency))""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS currencies (
                            id TEXT PRIMARY KEY,
                            name TEXT NOT NULL,
                            symbol TEXT NOT NULL,
                            issuer TEXT NOT NULL,
                            created_at INTEGER NOT NULL,
                            supply INTEGER NOT NULL,
                            bank INTEGER NOT NULL)""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS pools (
                            a TEXT NOT NULL,
                            b TEXT NOT NULL,
                            opener TEXT NOT NULL,
                            opened_at INTEGER NOT NULL,
                            reserve_a INTEGER NOT NULL,
                            reserve_b INTEGER NOT NULL,
                            PRIMARY KEY (a, b))""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS price_history (
                            pool TEXT NOT NULL,
                            ts INTEGER NOT NULL,
                            rate REAL NOT NULL)""");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_price_history ON price_history(pool, ts)");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS shops (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            owner TEXT NOT NULL,
                            world TEXT NOT NULL,
                            sign_x INTEGER NOT NULL, sign_y INTEGER NOT NULL, sign_z INTEGER NOT NULL,
                            chest_x INTEGER NOT NULL, chest_y INTEGER NOT NULL, chest_z INTEGER NOT NULL,
                            item TEXT NOT NULL,
                            amount INTEGER NOT NULL,
                            price INTEGER NOT NULL,
                            currency TEXT NOT NULL)""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS pool_shares (
                            a TEXT NOT NULL,
                            b TEXT NOT NULL,
                            player TEXT NOT NULL,
                            shares INTEGER NOT NULL,
                            PRIMARY KEY (a, b, player))""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS ledger_events (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            ts INTEGER NOT NULL,
                            currency TEXT NOT NULL,
                            type TEXT NOT NULL,
                            actor TEXT,
                            target TEXT,
                            amount INTEGER NOT NULL,
                            note TEXT)""");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_ledger_events ON ledger_events(currency, id)");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS audit (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            ts INTEGER NOT NULL,
                            action TEXT NOT NULL,
                            actor TEXT,
                            details TEXT)""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS loans (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            lender TEXT NOT NULL,
                            borrower TEXT,
                            offered_to TEXT,
                            status TEXT NOT NULL,
                            currency TEXT NOT NULL,
                            principal INTEGER NOT NULL,
                            interest_bps INTEGER NOT NULL,
                            days INTEGER NOT NULL,
                            created_at INTEGER NOT NULL,
                            accepted_at INTEGER NOT NULL DEFAULT 0,
                            due_at INTEGER NOT NULL DEFAULT 0,
                            total INTEGER NOT NULL,
                            owed INTEGER NOT NULL,
                            collateral_currency TEXT NOT NULL DEFAULT '',
                            collateral_amount INTEGER NOT NULL DEFAULT 0,
                            collateral_held INTEGER NOT NULL DEFAULT 0)""");
                // Columns added after the first release of the schema.
                addColumnIfMissing(statement, "currencies", "fee_bps", "INTEGER NOT NULL DEFAULT 100");
                addColumnIfMissing(statement, "currencies", "tax_bps", "INTEGER NOT NULL DEFAULT 0");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS deposits (
                            currency TEXT PRIMARY KEY,
                            player TEXT NOT NULL,
                            item TEXT NOT NULL,
                            amount INTEGER NOT NULL,
                            created_at INTEGER NOT NULL)""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS pending_items (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            player TEXT NOT NULL,
                            item TEXT NOT NULL,
                            amount INTEGER NOT NULL)""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS requests (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            requester TEXT NOT NULL,
                            payer TEXT NOT NULL,
                            currency TEXT NOT NULL,
                            amount INTEGER NOT NULL,
                            note TEXT NOT NULL DEFAULT '',
                            created_at INTEGER NOT NULL,
                            expires_at INTEGER NOT NULL,
                            status TEXT NOT NULL DEFAULT 'PENDING')""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS notes (
                            id TEXT PRIMARY KEY,
                            currency TEXT NOT NULL,
                            amount INTEGER NOT NULL,
                            issuer TEXT NOT NULL,
                            created_at INTEGER NOT NULL,
                            redeemed INTEGER NOT NULL DEFAULT 0,
                            redeemed_by TEXT,
                            redeemed_at INTEGER)""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS atms (
                            world TEXT NOT NULL,
                            sx INTEGER NOT NULL, sy INTEGER NOT NULL, sz INTEGER NOT NULL,
                            bx INTEGER NOT NULL, by INTEGER NOT NULL, bz INTEGER NOT NULL,
                            owner TEXT NOT NULL,
                            fee_bps INTEGER NOT NULL DEFAULT 0,
                            uses INTEGER NOT NULL DEFAULT 0,
                            PRIMARY KEY (world, sx, sy, sz))""");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS tips (
                            world TEXT NOT NULL,
                            sx INTEGER NOT NULL, sy INTEGER NOT NULL, sz INTEGER NOT NULL,
                            cx INTEGER NOT NULL, cy INTEGER NOT NULL, cz INTEGER NOT NULL,
                            owner TEXT NOT NULL,
                            currency TEXT NOT NULL,
                            amount INTEGER NOT NULL,
                            total INTEGER NOT NULL DEFAULT 0,
                            count INTEGER NOT NULL DEFAULT 0,
                            PRIMARY KEY (world, sx, sy, sz))""");
                addColumnIfMissing(statement, "currencies", "bond_bps", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "notes", "kind", "TEXT NOT NULL DEFAULT 'NOTE'");
                addColumnIfMissing(statement, "notes", "matures_at", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "notes", "bonus", "INTEGER NOT NULL DEFAULT 0");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS tolls (
                            world TEXT NOT NULL,
                            sx INTEGER NOT NULL, sy INTEGER NOT NULL, sz INTEGER NOT NULL,
                            gx INTEGER NOT NULL, gy INTEGER NOT NULL, gz INTEGER NOT NULL,
                            owner TEXT NOT NULL,
                            currency TEXT NOT NULL,
                            amount INTEGER NOT NULL,
                            seconds INTEGER NOT NULL,
                            PRIMARY KEY (world, sx, sy, sz))""");
                addColumnIfMissing(statement, "currencies", "icon", "TEXT NOT NULL DEFAULT ''");
                addColumnIfMissing(statement, "currencies", "description", "TEXT NOT NULL DEFAULT ''");
                addColumnIfMissing(statement, "currencies", "upkeep_at", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "currencies", "unused_since", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "currencies", "payout_allowance", "INTEGER NOT NULL DEFAULT -1");
                addColumnIfMissing(statement, "currencies", "payout_at", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "pool_shares", "locked_until", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "pools", "total_shares", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "shops", "type", "TEXT NOT NULL DEFAULT 'SELL'");
                addColumnIfMissing(statement, "shops", "price2", "INTEGER NOT NULL DEFAULT 0");
                addColumnIfMissing(statement, "shops", "currency2", "TEXT NOT NULL DEFAULT ''");
                addColumnIfMissing(statement, "shops", "pay_item", "TEXT NOT NULL DEFAULT ''");
                addColumnIfMissing(statement, "shops", "pay_amount", "INTEGER NOT NULL DEFAULT 0");
            }
        }
    }

    private static void addColumnIfMissing(Statement statement, String table, String column, String definition)
            throws SQLException {
        try (ResultSet columns = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (columns.next()) {
                if (column.equals(columns.getString("name"))) {
                    return;
                }
            }
        }
        statement.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
    }

    /**
     * Writes a consistent copy of the whole database to {@code target}, after every write queued before this call. Completes with
     * true when the file is written.
     */
    public java.util.concurrent.CompletableFuture<Boolean> backupTo(java.nio.file.Path target) {
        java.util.concurrent.CompletableFuture<Boolean> done = new java.util.concurrent.CompletableFuture<>();
        try {
            writer.execute(() -> {
                synchronized (connection) {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("VACUUM INTO '" + target.toAbsolutePath().toString().replace("'", "''") + "'");
                        done.complete(true);
                    } catch (SQLException e) {
                        logger.log(Level.WARNING, "Backup failed: " + e.getMessage());
                        done.completeExceptionally(e);
                    }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            done.completeExceptionally(e);
        }
        return done;
    }

    /** Blocks until every write queued so far has reached the database (used before reading history back). */
    public void flush() {
        try {
            writer.submit(() -> { }).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | java.util.concurrent.RejectedExecutionException e) {
            logger.warning("Could not flush pending writes: " + e.getMessage());
        }
    }

    /**
     * The first draft of this plugin priced every currency against a built-in
     * main currency. Its tables can't be converted, so they are cleared once
     * (nothing from that draft was ever meant to be kept).
     */
    private void dropVersionOneTables(Statement statement) throws SQLException {
        boolean old = false;
        try (ResultSet columns = statement.executeQuery("PRAGMA table_info(currencies)")) {
            while (columns.next()) {
                if ("reserve_main".equals(columns.getString("name"))) {
                    old = true;
                }
            }
        }
        if (old) {
            logger.warning("Found a database from an early GeoEconomy draft; clearing its currency tables.");
            statement.execute("DROP TABLE currencies");
            statement.execute("DROP TABLE IF EXISTS balances");
            statement.execute("DROP TABLE IF EXISTS accounts");
            statement.execute("DROP TABLE IF EXISTS price_history");
        }
    }

    /** Runs a query on the calling thread and maps every row. */
    public <T> List<T> query(String sql, Mapper<T> mapper, Object... args) {
        synchronized (connection) {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                bind(statement, args);
                try (ResultSet rs = statement.executeQuery()) {
                    List<T> rows = new ArrayList<>();
                    while (rs.next()) {
                        rows.add(mapper.map(rs));
                    }
                    return rows;
                }
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Query failed: " + sql, e);
                return List.of();
            }
        }
    }

    /** Queues a write on the storage thread. */
    public void update(String sql, Object... args) {
        try {
            writer.execute(() -> {
                synchronized (connection) {
                    try (PreparedStatement statement = connection.prepareStatement(sql)) {
                        bind(statement, args);
                        statement.executeUpdate();
                    } catch (SQLException e) {
                        logger.log(Level.SEVERE, "Write failed: " + sql, e);
                    }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            logger.warning("Dropped a write after shutdown: " + sql);
        }
    }

    /** Inserts a row immediately and returns its generated id (used for bounty ids). */
    public long insert(String sql, Object... args) {
        synchronized (connection) {
            try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                bind(statement, args);
                statement.executeUpdate();
                try (ResultSet keys = statement.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : -1L;
                }
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Insert failed: " + sql, e);
                return -1L;
            }
        }
    }

    public void audit(String action, String actor, String details) {
        update("INSERT INTO audit(ts, action, actor, details) VALUES(?, ?, ?, ?)",
                System.currentTimeMillis(), action, actor, details);
    }

    private static void bind(PreparedStatement statement, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            statement.setObject(i + 1, args[i]);
        }
    }

    @Override
    public void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warning("Storage writes did not finish within 10s.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (connection) {
            try {
                connection.close();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Closing the database failed", e);
            }
        }
    }
}
