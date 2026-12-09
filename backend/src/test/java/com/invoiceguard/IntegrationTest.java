package com.invoiceguard;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;

/**
 * Starts the whole application against the real PostgreSQL test database. Values set here
 * beat environment variables, so a developer's own settings cannot change test results.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = { "app.web-origin=https://web.example.test", "app.version=0123456789abcdef" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
public @interface IntegrationTest {
}
