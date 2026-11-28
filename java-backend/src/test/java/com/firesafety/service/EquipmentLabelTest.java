package com.firesafety.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EquipmentLabelTest {
    @Test
    void generatedLabelDecodesToTheExactEquipmentNumber() {
        assertEquals("FE-2026-0001", EquipmentLabel.decode(EquipmentLabel.render("FE-2026-0001")));
    }
}
