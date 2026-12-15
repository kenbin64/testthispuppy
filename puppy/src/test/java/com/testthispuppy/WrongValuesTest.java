package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The wrong value chosen for each kind of form field, and how the report describes it. */
class WrongValuesTest {

    private static FormField field(String type) {
        return new FormField("input", type, type, List.of());
    }

    @Test
    void picksAWrongValueForEachKindOfField() {
        assertEquals("not-an-email", WrongValues.forField(field("email"), true).orElseThrow());
        assertEquals("abc", WrongValues.forField(field("number"), true).orElseThrow());
        assertEquals("not-a-date", WrongValues.forField(field("date"), true).orElseThrow());
        assertEquals(WrongValues.MISSING_OPTION, WrongValues.forField(field("select"), true).orElseThrow());
        assertEquals("", WrongValues.forField(field("text"), true).orElseThrow(), "a required text box is left empty");
        assertEquals("", WrongValues.forField(field("textarea"), true).orElseThrow());
        assertEquals("", WrongValues.forField(field("tel"), true).orElseThrow());
        assertEquals(Optional.empty(), WrongValues.forField(field("text"), false), "an optional text box has no wrong value");
        assertEquals(Optional.empty(), WrongValues.forField(field("checkbox"), true));
        assertEquals(Optional.empty(), WrongValues.forField(field("file"), true));
    }

    @Test
    void describesWhatWasTriedForTheReport() {
        assertTrue(WrongValues.describe(field("name"), "").contains("required name left empty"));
        assertTrue(WrongValues.describe(field("customerId"), WrongValues.MISSING_OPTION).contains("option that does not exist"));
        assertEquals("email = \"not-an-email\"", WrongValues.describe(field("email"), "not-an-email"));
    }
}
