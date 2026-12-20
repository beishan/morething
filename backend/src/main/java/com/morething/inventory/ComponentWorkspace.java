package com.morething.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.*;

import static com.morething.inventory.InventoryController.*;

@RestController
@RequestMapping("/api/v1/component-workspace")
class ComponentWorkspace {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    ComponentWorkspace(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    record Field(String name, String unit, String type, String options) {}
    record Category(String name, String parent, String unit, List<Field> fields) {}
    record Settings(boolean cards, int revision, List<Category> categories) {}
    record Summary(String name, int count, int low) {}
    record Workspace(Settings settings, List<Summary> counts) {}
    record Change(int revision, String original, Category category) {}

    private long owner(Principal principal) {
        return jdbc.query("SELECT id FROM sys_user WHERE username = ? AND enabled",
                (r, i) -> r.getLong(1), principal.getName()).stream().findFirst().orElseThrow(InventoryController::missing);
    }

    private Settings settings(long owner) {
        return jdbc.query("SELECT * FROM component_workspace WHERE owner_id = ?", (r, i) -> {
            String json = r.getString("categories");
            try {
                return new Settings(r.getBoolean("card_view"), r.getInt("revision"),
                        json == null ? defaults() : List.of(mapper.readValue(json, Category[].class)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }, owner).stream().findFirst().orElseGet(() -> new Settings(true, 0, defaults()));
    }

    String filter(long owner, String name) {
        if (name.isEmpty()) return null;
        var all = settings(owner).categories();
        Set<String> selected = new HashSet<>();
        selected.add(name);
        // Parent categories can be created after their children.
        boolean changed;
        do {
            changed = false;
            for (Category c : all) if (selected.contains(c.parent())) changed |= selected.add(c.name());
        } while (changed);
        return encode(selected);
    }

    @GetMapping
    Workspace read(Principal principal) {
        long id = owner(principal);
        return new Workspace(settings(id), jdbc.query("""
                SELECT category, count(*), count(*) FILTER (WHERE quantity < minimum_quantity)
                FROM component WHERE owner_id = ? GROUP BY category ORDER BY category
                """, (r, i) -> new Summary(r.getString(1), r.getInt(2), r.getInt(3)), id));
    }

    @PutMapping("/view")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void view(Principal principal, @RequestParam boolean cards) {
        jdbc.update("""
                INSERT INTO component_workspace(owner_id, card_view) VALUES (?, ?)
                ON CONFLICT(owner_id) DO UPDATE SET card_view = excluded.card_view
                """, owner(principal), cards);
    }

    @PutMapping("/categories")
    @Transactional
    public Workspace change(Principal principal, @RequestBody Change change) throws java.io.IOException {
        long id = owner(principal);
        jdbc.queryForObject("SELECT id FROM sys_user WHERE id = ? FOR UPDATE", Long.class, id);
        Settings current = settings(id);
        if (current.revision() != change.revision()) throw conflict();
        var list = new ArrayList<>(current.categories());
        String old = text(change.original(), 80, false);
        Category input = change.category();
        String name = input == null ? "" : text(input.name(), 80, true);
        int index = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).name().equals(old)) index = i;
        if (!old.isEmpty() && index < 0 && !used(id, old)) throw conflict();
        if (input == null) {
            if (index < 0 || used(id, old) || list.stream().anyMatch(c -> c.parent().equals(old))) throw conflict();
            list.remove(index);
        } else {
            if (input.fields() == null || input.fields().size() > 40) throw invalid();
            if (!name.equals(old) && used(id, name)) throw conflict();
            Category category = new Category(name, text(input.parent(), 80, false), text(input.unit(), 16, true),
                    input.fields().stream().map(f -> {
                        if (f == null || !List.of("文本", "数值", "下拉选择").contains(String.valueOf(f.type()))) throw invalid();
                        String options = text(f.options(), 500, false);
                        if (f.type().equals("下拉选择") && options.replaceAll("[,，\\s]", "").isEmpty()) throw invalid();
                        return new Field(text(f.name(), 80, true), text(f.unit(), 32, false), f.type(), options);
                    }).toList());
            if (index < 0) list.add(category);
            else list.set(index, category);
            if (!old.isEmpty() && !old.equals(name)) {
                list.replaceAll(c -> c.parent().equals(old) ? new Category(c.name(), name, c.unit(), c.fields()) : c);
                jdbc.update("UPDATE component SET category = ? WHERE owner_id = ? AND category = ?", name, id, old);
            }
        }
        validate(list);
        String json = mapper.writeValueAsString(list);
        jdbc.update("""
                INSERT INTO component_workspace(owner_id, categories, revision) VALUES (?, ?::jsonb, 1)
                ON CONFLICT(owner_id) DO UPDATE SET categories = excluded.categories, revision = component_workspace.revision + 1
                """, id, json);
        return read(principal);
    }

    private boolean used(long id, String name) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM component WHERE owner_id = ? AND category = ?)", Boolean.class, id, name));
    }

    private void validate(List<Category> list) {
        if (list.size() > 500) throw invalid();
        Map<String, Category> byName = new HashMap<>();
        for (Category c : list) if (byName.put(c.name(), c) != null) throw conflict();
        for (Category root : list) {
            Set<String> seen = new HashSet<>(), names = new HashSet<>();
            for (Category c = root; ; c = byName.get(c.parent())) {
                if (c == null || !seen.add(c.name()) || seen.size() > 8) throw invalid();
                for (Field field : c.fields()) if (!names.add(field.name()) || names.size() > 40) throw invalid();
                if (c.parent().isEmpty()) break;
            }
        }
    }

    private static ResponseStatusException invalid() { return new ResponseStatusException(HttpStatus.BAD_REQUEST); }
    private static ResponseStatusException conflict() { return new ResponseStatusException(HttpStatus.CONFLICT); }

    private static List<Category> defaults() {
        return List.of(
                template("显示器件", "", "块", "屏幕尺寸:英寸,分辨率:px,驱动芯片,接口,工作电压:V,外形尺寸:mm"),
                template("OLED 屏幕", "显示器件", "块", "显示颜色,I2C 地址"),
                template("TFT 屏幕", "显示器件", "块", "触摸方式"),
                template("无源器件", "", "个", "封装"),
                template("电阻", "无源器件", "个", "阻值:kΩ,精度:%,功率:W"),
                template("电容", "无源器件", "个", "容量:µF,耐压:V,介质"),
                template("开发板", "", "块", "主控芯片,Flash:MB,接口,外形尺寸:mm"),
                template("传感器", "", "个", "测量范围,工作电压:V,接口"));
    }

    private static Category template(String name, String parent, String unit, String spec) {
        return new Category(name, parent, unit, Arrays.stream(spec.split(",")).map(s -> {
            String[] parts = s.split(":");
            String u = parts.length > 1 ? parts[1] : "";
            if (s.equals("接口")) return new Field(s, "", "下拉选择", "I2C,SPI,UART,USB-C,GPIO,并口");
            return new Field(parts[0], u, List.of("", "px", "V", "mm").contains(u) ? "文本" : "数值", "");
        }).toList());
    }
}
