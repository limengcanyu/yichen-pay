package io.github.rock.yichen.pay.app.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChannelSelectionTest {

    @Test
    void includesSingleChannel() {
        assertTrue(ChannelSelection.includes("fake", "fake"));
        assertTrue(ChannelSelection.includes("stripe", "stripe"));
    }

    @Test
    void includesChannelFromList() {
        assertTrue(ChannelSelection.includes("fake,stripe", "stripe"));
        assertTrue(ChannelSelection.includes("stripe,fake", "fake"));
    }

    @Test
    void trimsWhitespaceAroundItems() {
        assertTrue(ChannelSelection.includes("fake, stripe", "stripe"));
        assertTrue(ChannelSelection.includes(" fake ", "fake"));
    }

    @Test
    void rejectsSubstringMatches() {
        assertFalse(ChannelSelection.includes("skip-fake", "fake"));
        assertFalse(ChannelSelection.includes("fake-old", "fake"));
        assertFalse(ChannelSelection.includes("my-stripe", "stripe"));
    }

    @Test
    void rejectsUnrelatedAndEmptyConfig() {
        assertFalse(ChannelSelection.includes("fake", "stripe"));
        assertFalse(ChannelSelection.includes("", "fake"));
        assertFalse(ChannelSelection.includes(" , ", "fake"));
        assertFalse(ChannelSelection.includes(null, "fake"));
        assertFalse(ChannelSelection.includes("fake", null));
        assertFalse(ChannelSelection.includes("fake", " "));
    }
}
