package com.fargate.auth;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class SqliteAccountStore implements AccountStore {
    private final String path;
    private final String url;

    public SqliteAccountStore(String path) throws SQLException {
        this.path = path;
        File parent = new File(path).getAbsoluteFile().getParentFile();
        if (parent != null) parent.mkdirs();
        this.url = "jdbc:sqlite:" + path;
        try (Connection c = conn(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS accounts ("
                    + "username TEXT PRIMARY KEY, password_hash TEXT NOT NULL, "
                    + "salt TEXT NOT NULL, created_at TEXT NOT NULL)");
        }
    }

    private Connection conn() throws SQLException {
        return DriverManager.getConnection(url);
    }

    @Override
    public synchronized boolean create(Account a) throws SQLException {
        if (find(a.username()) != null) return false;
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO accounts (username, password_hash, salt, created_at) VALUES (?,?,?,?)")) {
            ps.setString(1, a.username());
            ps.setString(2, a.passwordHash());
            ps.setString(3, a.salt());
            ps.setString(4, a.createdAt());
            ps.executeUpdate();
            return true;
        }
    }

    @Override
    public Account find(String username) throws SQLException {
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM accounts WHERE username = ?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new Account(rs.getString("username"), rs.getString("password_hash"),
                        rs.getString("salt"), rs.getString("created_at"));
            }
        }
    }

    @Override
    public List<Map<String, Object>> list() throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = conn(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT username, created_at FROM accounts")) {
            while (rs.next()) {
                out.add(Map.of("username", rs.getString(1), "created_at", rs.getString(2)));
            }
        }
        return out;
    }

    @Override
    public boolean delete(String username) throws SQLException {
        try (Connection c = conn(); PreparedStatement ps = c.prepareStatement(
                "DELETE FROM accounts WHERE username = ?")) {
            ps.setString(1, username);
            return ps.executeUpdate() > 0;
        }
    }

    @Override
    public String description() {
        return path;
    }
}
