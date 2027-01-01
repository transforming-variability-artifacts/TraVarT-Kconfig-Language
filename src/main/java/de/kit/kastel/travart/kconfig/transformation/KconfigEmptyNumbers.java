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
package de.kit.kastel.travart.kconfig.transformation;

import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigEmptyNumberNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigEmptyNumberNode.Value;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.parser.KconfigComparison;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.commons.lang3.tuple.MutablePair;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;

/**
 * Comparisons with a number that has no value, because the user does not see it
 * and no default applies. Its feature is not selected then. But if the number has
 * a <code>range</code> without <code>0</code>, Kconfig still compares the nearest
 * limit of it.
 */
final class KconfigEmptyNumbers {

    /** Kconfig names have no spaces, so this is never the name of a symbol. */
    private static final String SUFFIX = " without a value";

    private KconfigEmptyNumbers() {}

    /** Adds a node for every number that needs this. */
    static void addTo(final KconfigGraph graph) {
        FormulaFactory f = KconfigExpressions.createFactory();
        Set<String> visited = new HashSet<>();
        List.copyOf(graph.nodes().values()).forEach(n -> addTo(n, graph, visited, f));
    }

    private static void addTo(KconfigNode node, KconfigGraph graph, Set<String> visited, FormulaFactory f) {
        if (!(node instanceof KconfigIntNode number) || number.getRanges().isEmpty() || !visited.add(node.getName())) {
            return;
        }
        // The conditions can compare other numbers
        List<Formula> conditions = conditions(node, graph, f);
        Stream.concat(
                        conditions.stream(),
                        Stream.concat(
                                number.getRanges().stream()
                                        .flatMap(r -> KconfigExpressions.readRanges(List.of(r), f).stream())
                                        .map(KconfigExpressions.Range::condition),
                                KconfigExpressions.readValues(node.getDefaults(), f).stream()
                                        .map(KconfigExpressions.Value::condition)))
                .flatMap(c -> c.variables().stream())
                .map(KconfigComparison::of)
                .flatMap(Optional::stream)
                .flatMap(c -> c.symbols().stream())
                .map(graph.nodes()::get)
                .filter(KconfigIntNode.class::isInstance)
                .forEach(n -> addTo(n, graph, visited, f));

        Formula noneBefore = f.and(conditions.stream()
                .map(c -> KconfigPromptConditions.withoutUndefined(c, graph, f))
                .toList());
        noneBefore = f.and(
                noneBefore, KconfigNumbersAndTexts.hasValue(node, graph, f).negate());
        List<Value> values = new ArrayList<>();
        for (KconfigExpressions.Range range : KconfigExpressions.readRanges(number.getRanges(), f)) {
            Formula condition = KconfigPromptConditions.withoutUndefined(range.condition(), graph, f);
            // Every part is only true or false here, so A & !A can be left out
            Formula isUsed = new FormulaFactory().importFormula(f.and(noneBefore, condition));
            Optional<Integer> limit = nearestLimit(range, node);
            if (limit.isPresent() && isUsed.type() != FType.FALSE) {
                values.add(new Value(isUsed, limit.get()));
            }
            noneBefore = f.and(noneBefore, condition.negate());
        }
        if (!values.isEmpty()) {
            graph.nodes().put(node.getName() + SUFFIX, new KconfigEmptyNumberNode(node.getName() + SUFFIX, values));
        }
    }

    /** An empty number counts as 0. Kconfig only changes it if it is outside of the range. */
    private static Optional<Integer> nearestLimit(KconfigExpressions.Range range, KconfigNode node) {
        boolean isHex = node instanceof KconfigHexNode;
        Optional<Integer> lower = KconfigComparison.toNumber(range.lower(), isHex);
        Optional<Integer> upper = KconfigComparison.toNumber(range.upper(), isHex);
        if (lower.isEmpty() || upper.isEmpty()) {
            return Optional.empty();
        }
        return lower.get() > 0 ? lower : upper.filter(u -> u < 0);
    }

    /** The <code>depends on</code> lines of the node and of all menus around it. */
    private static List<Formula> conditions(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        List<Formula> result = new ArrayList<>();
        for (KconfigNode current = node; current != null; current = current.getEnclosingNode()) {
            graph.dependencies().get(current).stream()
                    .filter(d -> !d.getRight())
                    .map(MutablePair::getLeft)
                    .map(f::importFormula)
                    .forEach(result::add);
        }
        return result;
    }

    static boolean isNeeded(final KconfigComparison comparison, final KconfigGraph graph) {
        return comparison.symbols().stream().anyMatch(s -> graph.nodes().containsKey(s + SUFFIX));
    }

    /** Returns when a comparison is met, also for numbers without a value. */
    static Formula compare(final KconfigComparison comparison, final KconfigGraph graph, final FormulaFactory f) {
        List<Value> left = values(comparison.left(), graph, f);
        if (comparison.isText() || !(graph.nodes().get(comparison.right()) instanceof KconfigIntNode)) {
            return compareWithConstant(comparison, left, f);
        }
        List<Value> right = values(comparison.right(), graph, f);
        Formula result = f.and(f.variable(comparison.toString()), noneOf(left, f), noneOf(right, f));
        for (Value first : left) {
            KconfigComparison mirrored = comparison.mirror();
            KconfigNode other = graph.nodes().get(comparison.right());
            result = f.or(
                    result,
                    f.and(
                            first.condition(),
                            noneOf(right, f),
                            f.variable(KconfigComparison.ofNumber(
                                            mirrored.left(), mirrored.operator(), first.number(), other)
                                    .toString())));
            for (Value second : right) {
                result = f.or(
                        result,
                        f.and(
                                first.condition(),
                                second.condition(),
                                f.constant(comparison.isMet(first.number(), second.number()))));
            }
        }
        for (Value second : right) {
            result = f.or(
                    result,
                    f.and(
                            second.condition(),
                            noneOf(left, f),
                            f.variable(KconfigComparison.ofNumber(
                                            comparison.left(),
                                            comparison.operator(),
                                            second.number(),
                                            graph.nodes().get(comparison.left()))
                                    .toString())));
        }
        return result;
    }

    private static Formula compareWithConstant(KconfigComparison comparison, List<Value> values, FormulaFactory f) {
        Formula result = f.variable(comparison.toString());
        // Without a range, an empty number comes before every other one
        boolean isMetWhenEmpty = comparison.operator().startsWith("<");
        Optional<Integer> constant = KconfigComparison.toNumber(comparison.right(), false);
        for (Value value : values) {
            boolean isMet =
                    constant.filter(c -> comparison.isMet(value.number(), c)).isPresent();
            if (isMet && !isMetWhenEmpty) {
                result = f.or(result, value.condition());
            } else if (!isMet && isMetWhenEmpty) {
                result = f.and(result, value.condition().negate());
            }
        }
        return result;
    }

    private static Formula noneOf(List<Value> values, FormulaFactory f) {
        return f.or(values.stream().map(Value::condition).toList()).negate();
    }

    /** The feature of the number is not selected then. The way back only needs this part. */
    private static List<Value> values(String symbol, KconfigGraph graph, FormulaFactory f) {
        return graph.nodes().get(symbol + SUFFIX) instanceof KconfigEmptyNumberNode empty
                ? empty.getValues().stream()
                        .map(v ->
                                new Value(f.and(f.literal(symbol, false), f.importFormula(v.condition())), v.number()))
                        .toList()
                : List.of();
    }
}
