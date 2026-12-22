package dev.quarkos.villagerreroller.picker;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Selects discovery candidates from data the client has already checked. */
public final class HallDiscovery {
    private HallDiscovery() {
    }

    public record Position(double x, double y, double z) {
        public double distanceSquared(Position other) {
            double dx = x - other.x;
            double dy = y - other.y;
            double dz = z - other.z;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    public record Candidate(UUID id, Position position, String profession, boolean eligible) {
    }

    public static List<Candidate> order(Position center, int radius, List<Candidate> candidates,
                                        Set<String> professionsWithPicks, Set<UUID> queued) {
        if (radius <= 0 || professionsWithPicks.isEmpty()) {
            return List.of();
        }
        double radiusSquared = (double) radius * radius;
        Set<UUID> seen = new HashSet<>(queued);
        return candidates.stream()
                .filter(candidate -> candidate.eligible() && professionsWithPicks.contains(candidate.profession()))
                .filter(candidate -> center.distanceSquared(candidate.position()) <= radiusSquared)
                .sorted(Comparator.comparingDouble((Candidate candidate) -> center.distanceSquared(candidate.position()))
                        .thenComparing(Candidate::id))
                .filter(candidate -> seen.add(candidate.id()))
                .toList();
    }

    public static List<Candidate> select(Position center, int radius, List<Candidate> candidates,
                                         Set<String> professionsWithPicks, Set<UUID> queued, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<Candidate> ordered = order(center, radius, candidates, professionsWithPicks, queued);
        return ordered.size() <= limit ? ordered : List.copyOf(ordered.subList(0, limit));
    }

    public static <T> List<T> collect(Position center, int radius, List<Candidate> candidates,
                                      Set<String> professionsWithPicks, Set<UUID> queued, int limit,
                                      Function<Candidate, T> resolver) {
        if (limit <= 0) {
            return List.of();
        }
        List<Candidate> ordered = order(center, radius, candidates, professionsWithPicks, queued);
        List<T> selected = new ArrayList<>(Math.min(ordered.size(), limit));
        for (Candidate candidate : ordered) {
            T resolved = resolver.apply(candidate);
            if (resolved != null) {
                selected.add(resolved);
                if (selected.size() >= limit) {
                    break;
                }
            }
        }
        return List.copyOf(selected);
    }
}
