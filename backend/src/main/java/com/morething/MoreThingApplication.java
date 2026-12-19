package com.morething;

import com.morething.auth.BootstrapCredentials;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class MoreThingApplication {
    public static void main(String[] args) {
        // Validate the resolved container environment without starting Spring or touching the database.
        if (args.length == 1 && "--check-bootstrap".equals(args[0])) {
            String problem = BootstrapCredentials.problem(System.getenv("MORETHING_BOOTSTRAP_USERNAME"),
                    System.getenv("MORETHING_BOOTSTRAP_PASSWORD"));
            if (problem != null) {
                System.err.println(problem);
                System.exit(2);
            }
            return;
        }
        SpringApplication.run(MoreThingApplication.class, args);
    }
}
