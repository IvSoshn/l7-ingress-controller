package ru.vsu.ingress.mirror;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResponseComparatorTest {
    private final ResponseComparator comparator = new ResponseComparator();

    @Test
    void identicalBodiesMatch() {
        assertTrue(comparator.matches(200, 200, "{\"a\":1}", "{\"a\":1}"));
    }

    @Test
    void jsonFieldOrderAndWhitespaceAreIgnored() {
        assertTrue(comparator.matches(200, 200, "{\"a\":1,\"b\":2}", "{ \"b\" : 2, \"a\" : 1 }"));
    }

    @Test
    void differentValuesDoNotMatch() {
        assertFalse(comparator.matches(200, 200, "{\"probability\":0.85}", "{\"probability\":0.82}"));
    }

    @Test
    void differentStatusDoesNotMatch() {
        assertFalse(comparator.matches(200, 500, "same", "same"));
    }
}
