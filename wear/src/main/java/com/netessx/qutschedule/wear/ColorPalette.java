package com.netessx.qutschedule.wear;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 课程配色：和手机端 {@code util/ColorPalette} 完全同一套规则与色值，
 * 这样手表上每门课的颜色和手机上看到的一致。
 *
 * <p>同名课程同色；不同课程优先分配尚未被占用的槽位。手表不引资源库，色值直接写死。
 */
final class ColorPalette {

    private static final int[] BLOCKS = {
            0xFFB4A7F5, 0xFFF3B98F, 0xFFA6D8A8, 0xFFF2A9CE,
            0xFFC3B2FF, 0xFF93D6D6, 0xFFFFB3AE, 0xFFE3CE8E,
    };

    private static final int CLUB = 0xFF8FD98F;
    private static final int RESEARCH = 0xFFCBA6EA;
    private static final int EXAM = 0xFFFFB3AE;
    private static final int OTHER = 0xFFB9C6CF;

    private static final Map<String, Integer> ASSIGNED = new HashMap<>();

    private ColorPalette() {
    }

    static void refresh(List<WatchData.Course> courses) {
        ASSIGNED.clear();
        if (courses == null || courses.isEmpty()) {
            return;
        }
        List<String> names = new ArrayList<>();
        for (WatchData.Course course : courses) {
            if (course == null || course.name == null || course.name.isEmpty()) {
                continue;
            }
            if (!"COURSE".equals(course.type)) {
                continue;
            }
            if (!names.contains(course.name)) {
                names.add(course.name);
            }
        }
        Collections.sort(names);

        boolean[] used = new boolean[BLOCKS.length];
        for (String name : names) {
            int slot = Math.floorMod(hash(name), BLOCKS.length);
            for (int probe = 0; probe < BLOCKS.length && used[slot]; probe++) {
                slot = (slot + 1) % BLOCKS.length;
            }
            used[slot] = true;
            ASSIGNED.put(name, slot);
        }
    }

    static int colorOf(WatchData.Course course) {
        if (course == null) {
            return BLOCKS[0];
        }
        String type = course.type == null ? "COURSE" : course.type;
        switch (type) {
            case "CLUB":
                return CLUB;
            case "RESEARCH":
                return RESEARCH;
            case "EXAM":
                return EXAM;
            case "OTHER":
                return OTHER;
            default:
                break;
        }
        String key = course.name == null ? "" : course.name;
        Integer slot = ASSIGNED.get(key);
        if (slot == null) {
            slot = Math.floorMod(hash(key), BLOCKS.length);
        }
        return BLOCKS[slot];
    }

    private static int hash(String value) {
        int hash = 0;
        for (int i = 0; i < value.length(); i++) {
            hash = hash * 31 + value.charAt(i);
        }
        return hash;
    }
}
