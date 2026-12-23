package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.reservation.service.SeatOrder.Block;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Assign within a single section. Build the physical runs before excluding occupied / unstocked seats. */
final class SeatAllocator {
    private SeatAllocator() {}

    record Pick(List<Seat> seats, String strategy) {}
    private record Run(Block block, List<Seat> seats, boolean circle) {
        int size() { return seats.size(); }
        int windows(int n) { return size() < n ? 0 : circle && n < size() ? size() : size()-n+1; }
        List<Seat> take(int start, int n) {
            if (start+n <= size()) return seats.subList(start,start+n);
            List<Seat> wrapped = new ArrayList<>(seats.subList(start,size()));
            wrapped.addAll(seats.subList(0,start+n-size()));
            return wrapped;
        }
    }

    static Pick choose(List<Block> blocks, Predicate<Seat> available, int count) {
        var runs = new ArrayList<Run>();
        for (var block : blocks) split(block, available, runs);
        if (count < 1 || count > runs.stream().mapToInt(Run::size).sum())
            throw new IllegalArgumentException("Invalid seat count");

        // Preserve uniform sampling among intact windows, including across the first table chair.
        int windows = runs.stream().mapToInt(run -> run.windows(count)).sum();
        if (windows > 0) {
            int start = ThreadLocalRandom.current().nextInt(windows);
            for (var run : runs) {
                if (start < run.windows(count)) return new Pick(run.take(start,count), "TOGETHER");
                start -= run.windows(count);
            }
        }

        // Prefer a single table even with gaps. Otherwise look for a close pair of
        // runs on one row before splitting the party across different rows.
        var rows = runs.stream().collect(Collectors.groupingBy(run -> run.block.row()));
        var tables = rows.values().stream().filter(row -> row.getFirst().block.table()
                && row.stream().mapToInt(Run::size).sum() >= count).toList();
        if (!tables.isEmpty()) {
            var table = tables.get(ThreadLocalRandom.current().nextInt(tables.size()));
            return new Pick(fill(table, count), "SAME_TABLE");
        }

        double best = Double.POSITIVE_INFINITY;
        Run first = null, second = null;
        for (var row : rows.values()) {
            if (row.getFirst().block.table()) continue;
            for (int i=0; i<row.size(); i++) {
                Run a = row.get(i);
                for (int j=i+1; j<row.size(); j++) {
                    Run b = row.get(j);
                    if (a.size()+b.size()<count) continue;
                    double gap = endDistance(a,b);
                    if (gap < best) {
                        best = gap;
                        first = a.size()>=b.size() ? a : b;
                        second = first==a ? b : a;
                    }
                }
            }
        }
        if (first != null) return new Pick(fill(List.of(first,second), count), "SAME_ROW");
        return new Pick(fill(runs, count), "NEARBY");
    }

    private static void split(Block block, Predicate<Seat> available, List<Run> out) {
        List<Seat> seats = block.seats();
        int start = 0;
        if (block.circular()) {
            // Break the ring at an unavailable place so its two neighbours never touch.
            while (start < seats.size() && available.test(seats.get(start))) start++;
            if (start == seats.size()) {
                out.add(new Run(block,seats,true));
                return;
            }
        }
        List<Seat> current = null;
        Seat prev = null;
        for (int i=0; i<seats.size(); i++) {
            Seat seat = seats.get((i+start)%seats.size());
            if (!available.test(seat)) {
                prev = null;
                continue;
            }
            if (prev == null || seat.getAssignmentPosition()!=null
                    && seat.getAssignmentPosition()!=prev.getAssignmentPosition()+1) {
                current = new ArrayList<>();
                out.add(new Run(block,current,false));
            }
            current.add(seat);
            prev = seat;
        }
    }

    private static double distanceToRun(Seat seat, Run run) {
        return Math.min(SeatOrder.distance(seat,run.seats.getFirst()), SeatOrder.distance(seat,run.seats.getLast()));
    }

    private static double endDistance(Run a, Run b) {
        return Math.min(distanceToRun(a.seats.getFirst(),b),distanceToRun(a.seats.getLast(),b));
    }

    private static List<Seat> fill(List<Run> runs, int count) {
        var rest = new ArrayList<>(runs);
        Collections.shuffle(rest);
        var first = Collections.max(rest, Comparator.comparingInt(Run::size));
        rest.remove(first);
        var result = new ArrayList<>(first.seats);
        Seat anchor = first.seats.get(first.size()/2);
        // Finish the anchor table before moving to another. Take the closest
        // contiguous slice, which can be in the middle of a neighbouring row.
        rest.sort(Comparator.<Run>comparingInt(run -> first.block.table() &&
                        run.block.row().equals(first.block.row()) ? 0 : 1)
                .thenComparingDouble(run -> run.seats.stream()
                        .mapToDouble(s -> SeatOrder.distance(s,anchor)).min().orElseThrow()));
        for (var run : rest) {
            int take = Math.min(run.size(),count-result.size());
            double cost=0, best=Double.POSITIVE_INFINITY;
            int offset=0;
            for (int i=0; i<run.windows(take)+take-1; i++) {
                cost+=SeatOrder.distance(anchor,run.seats.get(i%run.size()));
                if (i>=take) cost-=SeatOrder.distance(anchor,run.seats.get((i-take)%run.size()));
                if (i+1>=take && cost<best) {
                    best=cost;
                    offset=i+1-take;
                }
            }
            result.addAll(run.take(offset,take));
            if (result.size()==count) break;
        }
        return result;
    }
}
