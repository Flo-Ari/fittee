package com.fittee.app;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class WeightHistory {
    record Entry(LocalDate date, double kg) {}

    record Month(YearMonth month, Entry first, Entry last) {
        Double percent() {
            return first.date().equals(last.date()) ? null : 100 * (last.kg() - first.kg()) / first.kg();
        }
    }

    static List<Entry> entries(Backup.Data data) {
        return data.days().entrySet().stream().filter(entry -> entry.getValue().weight() != null)
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new Entry(entry.getKey(), entry.getValue().weight()))
                .collect(java.util.stream.Collectors.toList());
    }

    static Entry latest(Backup.Data data) {
        return data.days().entrySet().stream().filter(entry -> entry.getValue().weight() != null)
                .max(Map.Entry.comparingByKey())
                .map(entry -> new Entry(entry.getKey(), entry.getValue().weight())).orElse(null);
    }

    static List<Month> months(List<Entry> entries) {
        List<Month> months = new ArrayList<>();
        for (int first = 0; first < entries.size(); ) {
            Entry start = entries.get(first);
            YearMonth month = YearMonth.from(start.date());
            int next = first + 1;
            while (next < entries.size() && month.equals(YearMonth.from(entries.get(next).date()))) next++;
            months.add(new Month(month, start, entries.get(next - 1)));
            first = next;
        }
        return months;
    }

    private WeightHistory() {}
}
