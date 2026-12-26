package example;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;

// Do not scan the PostgreSQL fixture application in the same package.
@SpringBootConfiguration
@EnableAutoConfiguration
class OracleTestApplication {}
