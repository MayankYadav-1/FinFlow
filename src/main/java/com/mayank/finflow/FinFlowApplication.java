package com.mayank.finflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.TimeZone;

@SpringBootApplication
public class FinFlowApplication {
    public static void main(String[] args) {
        // Run the JVM in UTC, matching the database session. Some systems report
        // legacy zone names (e.g. "Asia/Calcutta" on Windows) that PostgreSQL rejects
        // when the JDBC driver sends them at connection time.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(FinFlowApplication.class, args);
    }
}
