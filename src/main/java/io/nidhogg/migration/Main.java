package io.nidhogg.migration;
import java.nio.file.Path;
import java.sql.DriverManager;
public class Main {
    public static void main(String[] args)throws Exception {
        if(args.length!=1){System.out.println("Usage: java -cp APP_AND_POSTGRES_DRIVER io.nidhogg.migration.Main MIGRATIONS_DIRECTORY; set JDBC_URL, JDBC_USER, JDBC_PASSWORD");return;}
        String url=System.getenv("JDBC_URL");if(url==null)throw new IllegalArgumentException("JDBC_URL required");
        try(var c=DriverManager.getConnection(url,System.getenv("JDBC_USER"),System.getenv("JDBC_PASSWORD"))){System.out.println("Applied: "+MigrationEngine.migrate(c,Path.of(args[0])));}
    }
}
