package com.api.rest.assured.base;

import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchema;

import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * The {@code pattern} keyword of a JSON schema is checked with Rhino, which the schema validator brings in and whose
 * version the framework overrides for a security fix (CVE-2025-66453). This fails if an override stops the two
 * working together: nothing else in the build runs a pattern.
 */
public class JsonSchemaPatternTest {

    private static final String SCHEMA = """
            {
              "type": "object",
              "properties": { "code": { "type": "string", "pattern": "^[A-Z]{3}-\\\\d{4}$" } },
              "required": ["code"]
            }
            """;

    @Test
    public void aValueThatMatchesThePatternPasses() {
        Assert.assertTrue(matchesJsonSchema(SCHEMA).matches("{\"code\":\"ABC-1234\"}"));
    }

    @Test
    public void aValueThatDoesNotMatchThePatternFails() {
        Assert.assertFalse(matchesJsonSchema(SCHEMA).matches("{\"code\":\"abc-12\"}"));
    }
}
