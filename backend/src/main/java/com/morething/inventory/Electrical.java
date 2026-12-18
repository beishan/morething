package com.morething.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static com.morething.inventory.DatasheetController.Spec;

final class Electrical {
    private Electrical() {}

    record Scale(String base, int power) {}
    record Rules(Map<String, String> names, Map<String, Scale> units, String scalar, String range) {}
    record Value(BigDecimal amount, String base) {
        String display() {
            return amount.stripTrailingZeros().toPlainString() + " " + base;
        }
    }

    static final Rules RULES = rules();
    private static final Pattern SCALAR = Pattern.compile(RULES.scalar());
    private static final Pattern RANGE = Pattern.compile(RULES.range());
    static final List<String> COLUMNS = List.of("min", "nom", "typ", "max");

    private static Rules rules() {
        Map<String, String> names = new LinkedHashMap<>();
        for (String row : List.of(
                "输出电压|Output Voltage|VOUT|V_OUT",
                "输入电压|Input Voltage|VIN|V_IN",
                "供电电压|电源电压|Supply Voltage|Power Supply Voltage",
                "参考电压|基准电压|Reference Voltage|VREF",
                "压差|压降电压|Dropout Voltage|VDROP",
                "输出电流|Output Current|IOUT|I_OUT",
                "输入电流|Input Current|IIN|I_IN",
                "静态电流|Quiescent Current|IQ|I_Q",
                "漏电流|泄漏电流|Leakage Current",
                "开关频率|Switching Frequency|FSW",
                "时钟频率|Clock Frequency|FCLK",
                "带宽|Bandwidth|BW",
                "功耗|耗散功率|Power Dissipation",
                "电阻|阻值|Resistance",
                "电容|容值|Capacitance",
                "电感|电感量|Inductance",
                "导通电阻|On Resistance|RDS(ON)|RDS_ON",
                "传播延迟|Propagation Delay|TPD",
                "上升时间|Rise Time",
                "下降时间|Fall Time",
                "工作温度|Operating Temperature",
                "分辨率|Resolution")) {
            String[] parts = row.split("\\|");
            for (String part : parts) names.put(part.toUpperCase(Locale.ROOT), parts[0]);
        }
        Map<String, Scale> units = new LinkedHashMap<>();
        Map<String, Integer> prefixes = Map.ofEntries(Map.entry("", 0), Map.entry("p", -12),
                Map.entry("n", -9), Map.entry("u", -6), Map.entry("µ", -6), Map.entry("μ", -6),
                Map.entry("m", -3), Map.entry("k", 3), Map.entry("K", 3), Map.entry("M", 6), Map.entry("G", 9));
        for (String base : List.of("V", "A", "F", "H", "W", "Hz", "s", "Ω")) {
            prefixes.forEach((prefix, power) -> {
                Scale unit = new Scale(base, power);
                units.put(prefix + base, unit);
                if (base.equals("Ω")) {
                    units.put(prefix + "Ohm", unit);
                    units.put(prefix + "ohm", unit);
                }
            });
        }
        Map.ofEntries(Map.entry("伏", "V"), Map.entry("毫伏", "mV"), Map.entry("安", "A"),
                Map.entry("毫安", "mA"), Map.entry("微安", "uA"), Map.entry("欧姆", "Ω"),
                Map.entry("千欧", "kΩ"), Map.entry("兆欧", "MΩ"), Map.entry("毫秒", "ms"),
                Map.entry("微秒", "us"), Map.entry("赫兹", "Hz"), Map.entry("千赫", "kHz"),
                Map.entry("兆赫", "MHz"), Map.entry("瓦", "W"), Map.entry("毫瓦", "mW"))
                .forEach((alias, key) -> units.put(alias, units.get(key)));
        for (String base : List.of("°C", "%", "bit", "dB")) units.put(base, new Scale(base, 0));
        units.put("℃", units.get("°C"));
        units.put("bits", units.get("bit"));
        // Shared with the browser. Limit exponents so malformed input cannot expand without bound.
        String number = "([+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]{1,2})?)";
        return new Rules(Map.copyOf(names), Map.copyOf(units),
                "^" + number + "\\s*([^\\s0-9]*)$",
                "^" + number + "\\s*(?:–|~|至|to|-)\\s*" + number + "$");
    }

    static String field(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ");
    }

    static String name(String input) {
        String label = field(input);
        return RULES.names().getOrDefault(label.toUpperCase(Locale.ROOT), label);
    }

    static List<String> key(Spec p) {
        return List.of(name(p.name()), field(p.variant()), field(p.conditions()));
    }

    static Value parse(String input, String unit) {
        var m = SCALAR.matcher(field(input).replace('−', '-'));
        if (!m.matches()) return null;
        var scale = RULES.units().get(m.group(2).isEmpty() ? field(unit) : m.group(2));
        if (scale == null || (!field(unit).isEmpty() && !scale.equals(RULES.units().get(field(unit))))) return null;
        return new Value(new BigDecimal(m.group(1)).scaleByPowerOfTen(scale.power()), scale.base());
    }

    // No implicit conversion between an unqualified value, NOM and TYP.
    static Map<String, String> cells(Spec p) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String col : COLUMNS) {
            String value = switch (col) {
                case "min" -> p.min();
                case "nom" -> p.nom();
                case "typ" -> p.typ();
                default -> p.max();
            };
            if (!field(value).isEmpty()) result.put(col, field(value));
        }
        if (result.isEmpty()) {
            var range = RANGE.matcher(field(p.value()).replace('−', '-'));
            if (range.matches()) {
                result.put("min", range.group(1));
                result.put("max", range.group(2));
            } else result.put("value", field(p.value()));
        }
        return result;
    }

    static List<String> signature(Spec p) {
        List<String> result = new ArrayList<>();
        for (var cell : cells(p).entrySet()) {
            String value = cell.getValue();
            boolean tolerance = value.startsWith("±");
            var number = parse(tolerance ? value.substring(1) : value, p.unit());
            if (number == null) return List.of();
            result.add(cell.getKey() + "=" + (tolerance ? "±" : "") + number.display());
        }
        return result;
    }
}
