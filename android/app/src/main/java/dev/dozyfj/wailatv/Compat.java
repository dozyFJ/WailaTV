package dev.dozyfj.wailatv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Проверка совместимости патчей с выбранным APK (пакет + версия). */
final class Compat {
    static final int NOT_FOR_APP = 0;
    static final int SUPPORTED = 1;
    static final int WRONG_VERSION = 2;
    static final int UNIVERSAL = 3;

    static final class Report {
        final List<Bundles.Patch> supported = new ArrayList<>();
        final List<Bundles.Patch> wrongVersion = new ArrayList<>();
        final List<Bundles.Patch> universal = new ArrayList<>();
        /** Версии приложения, для которых есть патчи, от более новой к старой, с числом патчей. */
        final LinkedHashMap<String, Integer> versions = new LinkedHashMap<>();
        boolean anyVersion;

        int specific() { return supported.size() + wrongVersion.size(); }

        String recommended() {
            String best = null;
            int bestCount = -1;
            for (Map.Entry<String, Integer> entry : versions.entrySet()) {
                if (entry.getValue() > bestCount) {
                    best = entry.getKey();
                    bestCount = entry.getValue();
                }
            }
            return best;
        }
    }

    private Compat() {}

    static int state(Bundles.Patch patch, String packageName, String version) {
        if (patch.targets == null) {
            return UNIVERSAL;
        }
        boolean mentioned = false;
        for (Bundles.Target target : patch.targets) {
            if (!target.packageName.equals(packageName)) {
                continue;
            }
            mentioned = true;
            if (target.versions == null || (version != null && target.versions.contains(version))) {
                return SUPPORTED;
            }
        }
        return mentioned ? WRONG_VERSION : NOT_FOR_APP;
    }

    static Report check(List<Bundles.Patch> patches, String packageName, String version) {
        Report report = new Report();
        Map<String, Integer> counts = new HashMap<>();
        for (Bundles.Patch patch : patches) {
            int state = state(patch, packageName, version);
            if (state == SUPPORTED) {
                report.supported.add(patch);
            } else if (state == WRONG_VERSION) {
                report.wrongVersion.add(patch);
            } else if (state == UNIVERSAL) {
                report.universal.add(patch);
            }
            if (patch.targets != null) {
                for (Bundles.Target target : patch.targets) {
                    if (!target.packageName.equals(packageName)) {
                        continue;
                    }
                    if (target.versions == null) {
                        report.anyVersion = true;
                    } else {
                        for (String v : target.versions) {
                            Integer old = counts.get(v);
                            counts.put(v, old == null ? 1 : old + 1);
                        }
                    }
                }
            }
        }
        List<String> sorted = new ArrayList<>(counts.keySet());
        Collections.sort(sorted, (a, b) -> compareVersions(b, a));
        for (String v : sorted) {
            report.versions.put(v, counts.get(v));
        }
        return report;
    }

    /** Пакеты, для которых в библиотеке есть патчи: пакет → (число патчей, версии). */
    static TreeMap<String, List<Bundles.Patch>> byPackage(List<Bundles.Patch> patches) {
        TreeMap<String, List<Bundles.Patch>> map = new TreeMap<>();
        for (Bundles.Patch patch : patches) {
            if (patch.targets == null) {
                continue;
            }
            for (Bundles.Target target : patch.targets) {
                List<Bundles.Patch> list = map.get(target.packageName);
                if (list == null) {
                    list = new ArrayList<>();
                    map.put(target.packageName, list);
                }
                if (!list.contains(patch)) {
                    list.add(patch);
                }
            }
        }
        return map;
    }

    /** Сравнение версий по числовым частям: 20.13.41 > 20.9.2. */
    static int compareVersions(String a, String b) {
        String[] left = a.split("[^0-9]+");
        String[] right = b.split("[^0-9]+");
        int length = Math.max(left.length, right.length);
        for (int i = 0; i < length; i++) {
            long l = i < left.length && !left[i].isEmpty() ? parse(left[i]) : 0;
            long r = i < right.length && !right[i].isEmpty() ? parse(right[i]) : 0;
            if (l != r) {
                return l < r ? -1 : 1;
            }
        }
        return a.compareTo(b);
    }

    private static long parse(String digits) {
        try {
            return Long.parseLong(digits.length() > 15 ? digits.substring(0, 15) : digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
