package com.fittee.app;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class FoodCatalog {
    record Food(String name, String group, List<String> aliases, String portion,
                double grams, int kcalPer100, String source) {
        double calories(double weight) {
            if (!Double.isFinite(weight) || weight < 0 || weight > 100_000) {
                throw new IllegalArgumentException("克数须为 0–100000");
            }
            return weight * kcalPer100 / 100d;
        }
    }

    private final List<Food> foods;

    FoodCatalog(InputStream input) throws IOException {
        List<Food> loaded = new ArrayList<>();
        try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                String[] fields = line.split("\t", -1);
                if (fields.length != 7) throw new IOException("本地食物库条目格式错误");
                loaded.add(new Food(fields[0], fields[1], List.of(fields[2].split(",")), fields[3],
                        Double.parseDouble(fields[4]), Integer.parseInt(fields[5]), fields[6]));
            }
        }
        foods = List.copyOf(loaded);
    }

    List<String> groups() {
        List<String> groups = new ArrayList<>();
        for (Food food : foods) {
            if (!groups.contains(food.group())) groups.add(food.group());
        }
        return groups;
    }

    List<Food> search(String query, String group) {
        String term = normalize(query);
        List<Food> result = new ArrayList<>();
        for (Food food : foods) {
            if (group != null && !group.equals(food.group())) continue;
            if (term.isEmpty() || matchRank(food, term) < 3) result.add(food);
        }
        if (!term.isEmpty()) result.sort(Comparator.comparingInt(food -> matchRank(food, term)));
        return result;
    }

    Food exact(String candidate) {
        String term = normalize(candidate);
        for (Food food : foods) {
            if (matchRank(food, term) == 0) return food;
        }
        return null;
    }

    private static int matchRank(Food food, String term) {
        String name = normalize(food.name());
        if (name.equals(term) || food.aliases().contains(term)) return 0;
        if (name.startsWith(term) || food.aliases().stream().anyMatch(alias -> alias.startsWith(term))) return 1;
        if (name.contains(term) || food.aliases().stream().anyMatch(alias -> alias.contains(term))) return 2;
        return 3;
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).strip().replace('(', '（').replace(')', '）')
                .replaceAll("[\\s\\u3000]+", "");
    }
}
