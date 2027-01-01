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

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.KconfigUnknownNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions.Select;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.apache.commons.collections4.ListValuedMap;
import org.apache.commons.collections4.multimap.ArrayListValuedHashMap;
import org.apache.commons.lang3.tuple.MutablePair;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Variable;

/**
 * Symbols that are used in a <code>depends on</code> or <code>select</code>, but
 * not defined in the file. In Kconfig, they always have the value <code>n</code>,
 * and selecting them has no effect. Selecting a symbol of a choice has no effect
 * either.
 * <ul>
 * <li>One-way: they are replaced by <code>n</code>.</li>
 * <li>Round trip: they become a feature that is never selected, with the attribute
 * <code>undefined</code>. A <code>select</code> without an effect is stored in the
 * attribute <code>undefinedSelect</code>, because a constraint would restrict the
 * selecting feature.</li>
 * </ul>
 */
public final class KconfigUndefinedSymbols {

    public static final String ATTRIBUTE = "undefined";
    public static final String SELECT_ATTRIBUTE = "undefinedSelect";

    private static final String SEPARATOR = "; ";
    private static final String IF = " if ";

    private KconfigUndefinedSymbols() {}

    /**
     * Returns a copy of the graph in which all undefined symbols are replaced by
     * <code>n</code>. The same is done for numbers and texts, because they count as
     * <code>n</code> in a condition.
     */
    public static KconfigGraph replace(final KconfigGraph graph) {
        Map<String, KconfigNode> nodes = new LinkedHashMap<>(graph.nodes());
        nodes.values().removeIf(KconfigUnknownNode.class::isInstance);
        return copy(graph, nodes, s -> s instanceof KconfigUnknownNode || KconfigValueNode.isNumberOrText(s));
    }

    /**
     * Returns a copy of the graph without every <code>select</code> that has no
     * effect. Only numbers and texts are replaced by <code>n</code>.
     */
    public static KconfigGraph removeSelects(final KconfigGraph graph) {
        return copy(graph, graph.nodes(), KconfigValueNode::isNumberOrText);
    }

    private static KconfigGraph copy(
            KconfigGraph graph, Map<String, KconfigNode> nodes, Predicate<KconfigNode> isReplaced) {
        ListValuedMap<KconfigNode, MutablePair<Formula, Boolean>> dependencies = new ArrayListValuedHashMap<>();
        graph.dependencies()
                .keySet()
                .forEach(node -> graph.dependencies().get(node).forEach(dependency -> {
                    Formula formula = dependency.getLeft();
                    boolean isSelect = dependency.getRight();
                    // A comparison such as "N=5" has no node
                    boolean hasOtherSelects = isSelect
                            && formula.variables().stream()
                                    .map(v -> graph.nodes().get(v.name()))
                                    .filter(Objects::nonNull)
                                    .anyMatch(s -> !canBeSelected(s) || isReplaced.test(s));
                    Formula result = hasOtherSelects
                            ? withoutOtherSelects(formula, graph, isReplaced)
                            : replace(formula, graph, isReplaced);
                    // "depends on y" restricts nothing
                    if (result.type() != FType.TRUE) {
                        dependencies.put(node, MutablePair.of(result, isSelect));
                    }
                }));
        return new KconfigGraph(nodes, dependencies);
    }

    private static Formula withoutOtherSelects(Formula selects, KconfigGraph graph, Predicate<KconfigNode> isReplaced) {
        FormulaFactory f = selects.factory();
        return f.and(KconfigExpressions.splitSelects(selects).stream()
                .filter(s -> hasEffect(s, graph)
                        && !isReplaced.test(graph.nodes().get(s.symbol().name())))
                .map(s -> f.implication(replace(s.condition(), graph, isReplaced), s.symbol()))
                .toList());
    }

    private static Formula replace(Formula formula, KconfigGraph graph, Predicate<KconfigNode> isReplaced) {
        Formula result = formula;
        for (Variable symbol : formula.variables()) {
            if (isReplaced.test(graph.nodes().get(symbol.name()))) {
                result = result.substitute(symbol, formula.factory().falsum());
            }
        }
        return result;
    }

    private static boolean hasEffect(Select select, KconfigGraph graph) {
        return canBeSelected(graph.nodes().get(select.symbol().name()));
    }

    /** In a choice, only the user and the default value of the choice decide. */
    private static boolean canBeSelected(KconfigNode symbol) {
        return !(symbol instanceof KconfigUnknownNode) && !(symbol.getEnclosingNode() instanceof KconfigChoice);
    }

    private static Stream<Select> selectsWithoutEffect(KconfigNode node, KconfigGraph graph) {
        return graph.dependencies().get(node).stream()
                .filter(MutablePair::getRight)
                .flatMap(d -> KconfigExpressions.splitSelects(d.getLeft()).stream())
                .filter(s -> !hasEffect(s, graph));
    }

    /**
     * Finds every <code>select</code> of a symbol of a choice. It has no effect, which
     * is probably not what the author of the file wants.
     *
     * @param graph the complete graph
     * @return one text for each of them
     */
    public static List<String> findSelectsInChoices(final KconfigGraph graph) {
        return graph.nodes().values().stream()
                .flatMap(node -> selectsWithoutEffect(node, graph)
                        .map(Select::symbol)
                        .filter(s -> !(graph.nodes().get(s.name()) instanceof KconfigUnknownNode))
                        .map(s -> node.getName() + " selects " + s.name() + ", but " + s.name()
                                + " is a symbol of a choice"))
                .toList();
    }

    /**
     * Marks the features of undefined symbols, and stores every <code>select</code>
     * without an effect.
     *
     * @param graph the complete graph
     */
    public static void addTo(final FeatureModel fm, final KconfigGraph graph) {
        FormulaFactory f = KconfigExpressions.createFactory();
        for (KconfigNode node : graph.nodes().values()) {
            Feature feature = TraVarTUtils.getFeature(fm, node.getName());
            if (node instanceof KconfigUnknownNode) {
                TraVarTUtils.addAttribute(feature, ATTRIBUTE, true);
                TraVarTUtils.addOwnConstraint(
                        fm, TraVarTUtils.buildConstraintFromFormula(f.literal(node.getName(), false)));
                continue;
            }
            List<String> selects = selectsWithoutEffect(node, graph)
                    .map(KconfigUndefinedSymbols::toText)
                    .toList();
            if (!selects.isEmpty()) {
                TraVarTUtils.addAttribute(
                        feature, SELECT_ATTRIBUTE, KconfigPrompts.toUvlText(String.join(SEPARATOR, selects)));
            }
        }
    }

    private static String toText(Select select) {
        String symbol = select.symbol().name();
        return select.condition().type() == FType.TRUE
                ? symbol
                : symbol + IF + KconfigExpressions.write(select.condition());
    }

    public static boolean isUndefined(final Feature feature) {
        return Boolean.TRUE.equals(TraVarTUtils.getAttributeValue(feature, ATTRIBUTE));
    }

    /** The way back: reads every <code>select</code> without an effect. */
    public static void readSelects(final FeatureModel fm, final KconfigGraph graph, final FormulaFactory f) {
        for (KconfigNode node : graph.nodes().values()) {
            if (TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(fm, node.getName()), SELECT_ATTRIBUTE)
                    instanceof String text) {
                List<Formula> selects = new ArrayList<>();
                for (String select : text.split(Pattern.quote(SEPARATOR))) {
                    String[] parts = select.split(IF, 2);
                    Formula condition = parts.length == 1 ? f.verum() : KconfigExpressions.readCondition(parts[1], f);
                    selects.add(f.implication(condition, f.variable(parts[0])));
                }
                addSelects(node, graph, f.and(selects), f);
            }
        }
    }

    /** All select statements of a node are kept in one formula. */
    private static void addSelects(KconfigNode node, KconfigGraph graph, Formula selects, FormulaFactory f) {
        for (MutablePair<Formula, Boolean> dependency : graph.dependencies().get(node)) {
            if (dependency.getRight()) {
                dependency.setLeft(f.and(dependency.getLeft(), selects));
                return;
            }
        }
        graph.dependencies().put(node, MutablePair.of(selects, true));
    }
}
