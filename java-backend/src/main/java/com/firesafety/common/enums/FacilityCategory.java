package com.firesafety.common.enums;

import java.util.Arrays;
import java.util.List;

/** Public building-level facility categories; system names and exact locations stay private. */
public enum FacilityCategory {
    FIRE_ALARM("fire_alarm", "火灾自动报警"),
    FIRE_HYDRANT("fire_hydrant", "消火栓系统"),
    SPRINKLER("sprinkler", "自动喷水灭火"),
    EMERGENCY_LIGHTING("emergency_lighting", "应急照明疏散"),
    SMOKE_CONTROL("smoke_control", "防排烟系统"),
    FIRE_DOOR("fire_door", "防火分隔"),
    OTHER("other", "其他设施");

    private final String code;
    private final String label;

    FacilityCategory(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String code() { return code; }
    public String label() { return label; }

    public static FacilityCategory fromCode(String value) {
        return Arrays.stream(values()).filter(category -> category.code.equals(value)).findFirst().orElse(null);
    }

    public static List<Option> options() {
        return Arrays.stream(values()).map(category -> new Option(category.code, category.label)).toList();
    }

    public record Option(String code, String label) {}
}
