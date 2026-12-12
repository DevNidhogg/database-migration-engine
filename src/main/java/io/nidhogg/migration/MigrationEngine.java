package io.nidhogg.migration;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;

/** PostgreSQL-specific, forward-only versioned migration runner. */
public final class MigrationEngine {
    private static final Pattern NAME=Pattern.compile("V([1-9][0-9]{0,17})__([A-Za-z0-9_-]+)\\.sql");
    private static final long LOCK=0x4e4944484f47474cL;
    public record Migration(long version,String name,String sql,String checksum) {}
    public static List<Migration> discover(Path dir)throws IOException {
        var result=new TreeMap<Long,Migration>();try(var paths=Files.list(dir)){for(Path p:paths.sorted().toList()){
            if(!p.getFileName().toString().endsWith(".sql"))continue;var m=NAME.matcher(p.getFileName().toString());if(!m.matches()||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid migration: "+p);
            if(Files.size(p)>2*1024*1024)throw new IOException("Migration exceeds 2 MiB");byte[] data=Files.readAllBytes(p);if(data.length>2*1024*1024)throw new IOException("Migration exceeds 2 MiB");String sql=new String(data,StandardCharsets.UTF_8);if(!Arrays.equals(data,sql.getBytes(StandardCharsets.UTF_8))||sql.isBlank())throw new IOException("Invalid UTF-8 or empty SQL");long version=Long.parseLong(m.group(1));String hash;try{hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}if(result.put(version,new Migration(version,p.getFileName().toString(),sql,hash))!=null)throw new IOException("Duplicate version "+version);if(result.size()>1000)throw new IOException("Too many migrations");
        }}return List.copyOf(result.values());
    }
    /** Caller owns the connection; requires an idle, dedicated auto-commit PostgreSQL connection. */
    public static List<Long> migrate(Connection c,Path dir)throws SQLException,IOException {
        var migrations=discover(dir);if(!c.getMetaData().getDatabaseProductName().equals("PostgreSQL")||!c.getAutoCommit()||c.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new SQLException("Dedicated PostgreSQL READ COMMITTED auto-commit connection required");
        var byVersion=new TreeMap<Long,Migration>();for(var m:migrations)byVersion.put(m.version,m);var applied=new ArrayList<Long>();
        c.setAutoCommit(false);try {
            // Transaction-scoped advisory lock serializes participating runners in this database.
            try(var s=c.createStatement()){s.execute("SET LOCAL lock_timeout = '30s'");s.execute("SELECT pg_advisory_xact_lock("+LOCK+")");s.execute("CREATE TABLE IF NOT EXISTS public.nidhogg_schema_history (version BIGINT PRIMARY KEY, name TEXT NOT NULL, checksum CHAR(64) NOT NULL, installed_at TIMESTAMPTZ NOT NULL DEFAULT now())");}
            long max=0;var installed=new HashSet<Long>();try(var s=c.createStatement();var rows=s.executeQuery("SELECT version,name,checksum FROM public.nidhogg_schema_history ORDER BY version")){while(rows.next()){long v=rows.getLong(1);var m=byVersion.get(v);if(m==null||!m.name.equals(rows.getString(2))||!m.checksum.equals(rows.getString(3)))throw new SQLException("Migration history differs at version "+v);installed.add(v);max=Math.max(max,v);}}
            for(var m:migrations){if(installed.contains(m.version))continue;if(m.version<=max)throw new SQLException("Out-of-order migration: "+m.name);
                // Scripts are trusted PostgreSQL SQL; JDBC handles SQL syntax, not a semicolon splitter.
                try(var s=c.createStatement()){s.execute(m.sql);while(s.getMoreResults()||s.getUpdateCount()!=-1){/* consume all results */}}
                try(var p=c.prepareStatement("INSERT INTO public.nidhogg_schema_history(version,name,checksum) VALUES (?,?,?)")){p.setLong(1,m.version);p.setString(2,m.name);p.setString(3,m.checksum);p.executeUpdate();}applied.add(m.version);
            }c.commit();return List.copyOf(applied);
        }catch(SQLException|RuntimeException|Error e){try{c.rollback();}catch(SQLException rollback){e.addSuppressed(rollback);try{c.close();}catch(SQLException close){e.addSuppressed(close);}}throw e;}finally{if(!c.isClosed())c.setAutoCommit(true);}
    }
}
