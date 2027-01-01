/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.test;

import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.constraint.AndConstraint;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.EquivalenceConstraint;
import de.vill.model.constraint.ExpressionConstraint;
import de.vill.model.constraint.ImplicationConstraint;
import de.vill.model.constraint.LiteralConstraint;
import de.vill.model.constraint.NotConstraint;
import de.vill.model.constraint.OrConstraint;
import de.vill.model.constraint.ParenthesisConstraint;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Lists all valid configurations of a small UVL model with Boolean features.
 */
final class UvlConfigurations {

    private UvlConfigurations() {}

    static Set<Set<String>> of(FeatureModel model) {
        return withFeature(model.getRootFeature()).stream()
                .filter(c -> model.getConstraints().stream().allMatch(r -> isMet(r, c)))
                .collect(Collectors.toSet());
    }

    /** Checks one configuration, also for models that are too large to list all of them. */
    static boolean isValid(FeatureModel model, Set<String> selected) {
        return selected.contains(model.getRootFeature().getFeatureName())
                && model.getFeatureMap().values().stream().allMatch(f -> isGroupMet(f, selected))
                && model.getConstraints().stream().allMatch(r -> isMet(r, selected));
    }

    private static boolean isGroupMet(Feature feature, Set<String> selected) {
        boolean isSelected = selected.contains(feature.getFeatureName());
        for (Group group : feature.getChildren()) {
            long number = group.getFeatures().stream()
                    .filter(f -> selected.contains(f.getFeatureName()))
                    .count();
            if (isSelected ? number < lower(group) || number > upper(group) : number > 0) {
                return false;
            }
        }
        return true;
    }

    private static int lower(Group group) {
        return switch (group.GROUPTYPE) {
            case OPTIONAL -> 0;
            case MANDATORY -> group.getFeatures().size();
            case OR, ALTERNATIVE -> 1;
            case GROUP_CARDINALITY -> group.getCardinality().lower;
        };
    }

    private static int upper(Group group) {
        return switch (group.GROUPTYPE) {
            case OPTIONAL, MANDATORY, OR -> group.getFeatures().size();
            case ALTERNATIVE -> 1;
            case GROUP_CARDINALITY -> group.getCardinality().upper;
        };
    }

    private static List<Set<String>> withFeature(Feature feature) {
        List<Set<String>> result = List.of(Set.of(feature.getFeatureName()));
        for (Group group : feature.getChildren()) {
            result = combine(result, ofGroup(group));
        }
        return result;
    }

    private static List<Set<String>> ofGroup(Group group) {
        int size = group.getFeatures().size();
        List<Set<String>> result = new ArrayList<>();
        for (int selection = 0; selection < 1 << size; selection++) {
            int selected = Integer.bitCount(selection);
            if (selected < lower(group) || selected > upper(group)) {
                continue;
            }
            List<Set<String>> options = List.of(Set.of());
            for (int i = 0; i < size; i++) {
                if ((selection >> i) % 2 == 1) {
                    options = combine(options, withFeature(group.getFeatures().get(i)));
                }
            }
            result.addAll(options);
        }
        return result;
    }

    private static List<Set<String>> combine(List<Set<String>> left, List<Set<String>> right) {
        List<Set<String>> result = new ArrayList<>();
        for (Set<String> first : left) {
            for (Set<String> second : right) {
                Set<String> union = new TreeSet<>(first);
                union.addAll(second);
                result.add(union);
            }
        }
        return result;
    }

    private static boolean isMet(Constraint constraint, Set<String> selected) {
        return switch (constraint) {
            case LiteralConstraint c -> selected.contains(c.getReference().getIdentifier());
            case NotConstraint c -> !isMet(c.getContent(), selected);
            case ParenthesisConstraint c -> isMet(c.getContent(), selected);
            case AndConstraint c -> c.getChildren().stream().allMatch(p -> isMet(p, selected));
            case OrConstraint c -> c.getChildren().stream().anyMatch(p -> isMet(p, selected));
            case ImplicationConstraint c -> !isMet(c.getLeft(), selected) || isMet(c.getRight(), selected);
            case EquivalenceConstraint c -> isMet(c.getLeft(), selected) == isMet(c.getRight(), selected);
            // The value of a number or text is not part of a configuration here
            case ExpressionConstraint c -> true;
            default -> throw new IllegalArgumentException("Not supported by this test: " + constraint);
        };
    }
}
