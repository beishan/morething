package com.morething.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.regex.Pattern;

import static com.morething.inventory.DatasheetArchive.modelKey;
import static com.morething.inventory.DatasheetController.*;
import static com.morething.inventory.Electrical.*;
import static com.morething.inventory.InventoryController.*;

@Service
class ComponentFinder {
    private final DatasheetArchive archive;

    ComponentFinder(DatasheetArchive archive) {
        this.archive = archive;
    }

    record Condition(String name, String column, String operator, Value threshold) {
        private static final Pattern QUERY = Pattern.compile("^([^<>=!]+)(>=|<=|=|>|<)(.+)$");

        static Condition parseQuery(String expression) {
            var match = QUERY.matcher(text(expression, 160, true));
            if (!match.matches()) throw invalid();
            String label = match.group(1).strip();
            String column = "value";
            int dot = label.lastIndexOf('.');
            if (dot > 0 && COLUMNS.contains(label.substring(dot + 1))) {
                column = label.substring(dot + 1);
                label = label.substring(0, dot);
            }
            Value threshold = parse(match.group(3), "");
            if (threshold == null) throw invalid();
            return new Condition(Electrical.name(text(label, 80, true)), column, match.group(2), threshold);
        }

        boolean accepts(Map<String, String> cells, String unit) {
            var actual = parse(cells.get(column), unit);
            if (actual == null || !actual.base().equals(threshold.base())) return false;
            int cmp = actual.amount().compareTo(threshold.amount());
            return switch (operator) {
                case "=" -> cmp == 0;
                case ">" -> cmp > 0;
                case "<" -> cmp < 0;
                case ">=" -> cmp >= 0;
                case "<=" -> cmp <= 0;
                default -> false;
            };
        }
    }

    record Check(String name, String variant, String conditions, String status, String reference, String candidate) {}
    record Comparison(String categoryStatus, List<Check> parameters, List<String> pinDifferences, String pinStatus, String caution) {}
    record Hit(Component component, List<Spec> matched, Comparison comparison) {}
    record Results(List<Hit> items, String nextBefore, String sourceModel) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Results find(long owner, String keyword, String packageType, int minStock, List<String> expressions,
                        Long sourceId, long before) {
        if (minStock < 0 || before < 1 || expressions.size() > 10) throw invalid();
        Map<String, List<Condition>> groups = new LinkedHashMap<>();
        for (String expression : expressions) {
            Condition condition = Condition.parseQuery(expression);
            groups.computeIfAbsent(condition.name(), k -> new ArrayList<>()).add(condition);
        }
        String pkg = modelKey(text(packageType, 80, false));
        var originalRow = sourceId == null ? null : archive.lookup(owner, sourceId);
        var source = originalRow == null ? null : originalRow.sheet();
        if (source != null) {
            String original = modelKey(source.packageType());
            if (original.isEmpty() || source.model().isBlank() || (!pkg.isEmpty() && !pkg.equals(original))) throw invalid();
            pkg = original;
        }
        var batch = archive.scan(owner, before, pkg, minStock, text(keyword, 160, false));
        List<Hit> hits = new ArrayList<>();
        String cursor = null;
        for (int i = 0; i < batch.size(); i++) {
            if (i == 50 || hits.size() == 20) {
                cursor = batch.get(i - 1).component().id();
                break;
            }
            var candidate = batch.get(i);
            Sheet sheet = candidate.sheet();
            if (source != null && (sheet.model().isBlank() || modelKey(sheet.model()).equals(modelKey(source.model())))) continue;
            String category = originalRow == null ? "" : originalRow.component().category();
            boolean knownCategory = !category.isBlank() && !candidate.component().category().isBlank();
            if (knownCategory && !category.equalsIgnoreCase(candidate.component().category())) continue;
            List<Spec> matched = new ArrayList<>();
            for (var p : sheet.parameters()) {
                var tests = groups.get(name(p.name()));
                if (tests == null) continue;
                var values = cells(p);
                // Bounds for one parameter must hold on the same variant and test row.
                if (tests.stream().allMatch(t -> t.accepts(values, p.unit()))) matched.add(p);
            }
            if (matched.stream().map(p -> name(p.name())).distinct().count() != groups.size()) continue;
            var comparison = source == null ? null : compare(source, sheet, knownCategory);
            if (source != null && comparison == null) continue;
            hits.add(new Hit(candidate.component(), matched, comparison));
        }
        return new Results(hits, cursor, source == null ? null : source.model());
    }

    private static Comparison compare(Sheet source, Sheet other, boolean knownCategory) {
        List<Check> checks = new ArrayList<>();
        boolean equivalent = false;
        Map<List<String>, List<Spec>> byKey = new HashMap<>();
        for (var p : other.parameters()) byKey.computeIfAbsent(key(p), k -> new ArrayList<>()).add(p);
        var seen = new HashSet<List<String>>();
        var duplicated = new HashSet<List<String>>();
        for (var p : source.parameters()) if (!seen.add(key(p))) duplicated.add(key(p));
        for (var p : source.parameters()) {
            var candidates = byKey.getOrDefault(key(p), List.of());
            var reference = signature(p);
            String status;
            String value = "";
            if (candidates.isEmpty()) status = "缺少同条件参数";
            else if (candidates.size() != 1 || duplicated.contains(key(p))) status = "多条记录需核对";
            else {
                var actual = candidates.getFirst();
                value = actual.value() + " " + actual.unit();
                var normalized = signature(actual);
                if (reference.isEmpty() || normalized.isEmpty()) status = "无法换算";
                else if (normalized.equals(reference)) {
                    status = "相同";
                    equivalent = true;
                } else status = "不同";
            }
            checks.add(new Check(p.name(), p.variant(), p.conditions(), status, p.value() + " " + p.unit(), value));
        }
        if (!equivalent) return null;
        var left = pinNames(source);
        var right = pinNames(other);
        var numbers = new TreeSet<>(left.keySet());
        numbers.addAll(right.keySet());
        List<String> differences = new ArrayList<>();
        for (String number : numbers) {
            String a = left.get(number), b = right.get(number);
            if (a == null || b == null || a.isEmpty() || !a.equals(b)) differences.add(number);
        }
        String pinStatus = left.isEmpty() || right.isEmpty() ? "缺少对应封装引脚"
                : differences.isEmpty() ? "已录脚号和名称一致" : "脚号、名称或覆盖范围不同";
        return new Comparison(knownCategory ? "分类一致" : "分类不完整，需确认器件功能", checks, differences, pinStatus,
                "仅供初筛，请核对器件功能、引脚定义、封装尺寸、额定值和测试条件后再决定是否替代。");
    }

    private static Map<String, String> pinNames(Sheet sheet) {
        Map<String, String> pins = new HashMap<>();
        for (var p : sheet.pins()) {
            if (!field(p.packageType()).isEmpty() && !modelKey(p.packageType()).equals(modelKey(sheet.packageType()))) continue;
            pins.merge(modelKey(p.number()), field(p.name()), (a, b) -> "");
        }
        return pins;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
}
