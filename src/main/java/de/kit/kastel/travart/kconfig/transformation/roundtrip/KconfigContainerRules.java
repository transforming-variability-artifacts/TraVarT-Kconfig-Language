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
package de.kit.kastel.travart.kconfig.transformation.roundtrip;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigModuleNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.transformation.KconfigModules;
import de.kit.kastel.travart.kconfig.transformation.KconfigNumbersAndTexts;
import de.kit.kastel.travart.kconfig.transformation.KconfigPromptConditions;
import de.kit.kastel.travart.kconfig.transformation.KconfigPrompts;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.EquivalenceConstraint;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.tuple.MutablePair;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Variable;

/**
 * Rules for menus and choices. The user does not select them: they are there
 * exactly if their conditions are met. A choice also needs at least one symbol
 * that can be selected.
 * <ul>
 * <li>Without a condition, the feature is mandatory.</li>
 * <li>Otherwise it is optional, and a constraint
 * <code>feature &lt;=&gt; condition</code> is created. If this constraint also
 * contains other conditions, every <code>depends on</code> gets its own
 * implication, so that it is found on the way back.</li>
 * </ul>
 */
final class KconfigContainerRules {

    private KconfigContainerRules() {}

    /**
     * A feature has only one parent. Therefore only the first dependency moves it,
     * and only if it is not part of a menu or choice.
     */
    static boolean canBeMoved(KconfigNode source, Feature sourceFeature, Feature targetFeature, FeatureModel fm) {
        if (source.getEnclosingNode() != null || sourceFeature.getParentFeature() != fm.getRootFeature()) {
            return false;
        }
        // Symbols that depend on each other must not become a circle
        for (Feature parent = targetFeature; parent != null; parent = parent.getParentFeature()) {
            if (parent == sourceFeature) {
                return false;
            }
        }
        return true;
    }

    /** Moves a feature and removes its old group if that is empty now. */
    static void move(Feature feature, Feature parent, GroupType type, FeatureModel fm) {
        Group oldGroup = feature.getParentGroup();
        TraVarTUtils.setGroup(fm, feature, parent, type);
        if (oldGroup.getFeatures().isEmpty()) {
            oldGroup.getParentFeature().getChildren().removeIf(g -> g == oldGroup);
        }
    }

    /** Moves a menu, choice, number or text below the first bool symbol that it depends on. */
    static void moveBelowDependency(KconfigNode node, KconfigGraph graph, FeatureModel fm) {
        Feature feature = TraVarTUtils.getFeature(fm, node.getName());
        for (Formula condition : conditions(node, graph, KconfigExpressions.createFactory())) {
            if (condition instanceof Variable symbol
                    && graph.nodes().get(symbol.name()) instanceof KconfigBooleanNode
                    && !(graph.nodes().get(symbol.name()) instanceof KconfigModuleNode)) {
                Feature target = TraVarTUtils.getFeature(fm, symbol.name());
                if (canBeMoved(node, feature, target, fm)) {
                    move(feature, target, GroupType.OPTIONAL, fm);
                }
                return;
            }
        }
    }

    /** Decides for all menus, choices and hidden symbols when they are there. */
    static void addTo(FeatureModel fm, KconfigGraph graph) {
        FormulaFactory f = KconfigExpressions.createFactory();
        // From the top to the bottom, because the parents have to be decided first
        List<Feature> features = new ArrayList<>(List.of(fm.getRootFeature()));
        for (int i = 0; i < features.size(); i++) {
            features.get(i).getChildren().forEach(g -> features.addAll(g.getFeatures()));
        }
        for (Feature feature : features) {
            KconfigNode node = graph.nodes().get(feature.getFeatureName());
            if (isDecidedByConditions(node)) {
                addTo(fm, node, feature, graph, f);
                if (KconfigValueNode.isNumberOrText(node)) {
                    KconfigNumbersAndTexts.addConstraints(fm, node, graph, f);
                }
            } else if (node instanceof KconfigValueNode<?> symbol && !(node instanceof KconfigModuleNode)) {
                addValueWithoutUser(fm, symbol, feature, graph, f);
            }
        }
    }

    /** The user cannot switch these elements on or off. */
    static boolean isDecidedByConditions(KconfigNode node) {
        return node instanceof KconfigMenuNode || KconfigValueNode.isNumberOrText(node);
    }

    private static void addTo(
            FeatureModel fm, KconfigNode node, Feature feature, KconfigGraph graph, FormulaFactory f) {
        Feature parent = feature.getParentFeature();
        List<Formula> conditions = conditions(node, graph, f);
        boolean isNeverThere = KconfigValueNode.isNumberOrText(node)
                ? conditions.contains(f.falsum())
                : isNeverVisible(node, graph, f);
        if (isNeverThere) {
            // Stands for "depends on n" on the way back, or for the missing prompt of a choice
            TraVarTUtils.setHidden(feature, true);
            conditions.remove(f.falsum());
            addConstraint(fm, f.literal(node.getName(), false));
        }
        // The position in the tree already says this
        boolean isBelowDependency =
                node.getEnclosingNode() == null && conditions.remove(f.variable(parent.getFeatureName()));
        Formula general = generalCondition(node, parent, graph, f);
        Formula self = f.variable(node.getName());
        if (isNeverThere) {
            conditions.forEach(c -> addConstraint(fm, f.implication(self, c)));
            return;
        }
        if (conditions.isEmpty()
                && f.and(conditionOfSymbols(node, graph, f), hasPromptOrValue(node, graph, f))
                                .type()
                        == FType.TRUE) {
            move(feature, parent, GroupType.MANDATORY, fm);
            return;
        }
        if (isBelowDependency || conditions.size() > 1 || general.type() != FType.TRUE) {
            conditions.forEach(c -> addConstraint(fm, f.implication(self, c)));
        }
        addConstraint(fm, f.equivalence(self, f.and(f.and(conditions), general)));
    }

    /** The user can never choose a node without a prompt or with <code>depends on n</code>. */
    private static boolean isNeverVisible(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        return KconfigPrompts.canHavePrompt(node) && node.getPrompt() == null
                || conditions(node, graph, f).contains(f.falsum());
    }

    /**
     * A symbol that the user cannot choose is there exactly if its default value
     * applies or if another symbol selects it. If its prompt has a condition, this
     * is only true as long as the condition is not met.
     */
    private static void addValueWithoutUser(
            FeatureModel fm, KconfigValueNode<?> symbol, Feature feature, KconfigGraph graph, FormulaFactory f) {
        Formula visible =
                isNeverVisible(symbol, graph, f) ? f.falsum() : KconfigPromptConditions.read(symbol, graph, f);
        if (visible.type() == FType.TRUE) {
            return;
        }
        Formula self = f.variable(symbol.getName());
        if (symbol.getEnclosingNode() instanceof KconfigChoice) {
            // Default values and select have no effect in a choice
            addConstraint(fm, f.implication(visible.negate(), self.negate()));
            return;
        }
        Feature parent = feature.getParentFeature();
        List<Formula> conditions = conditions(symbol, graph, f);
        if (symbol.getEnclosingNode() == null) {
            // The position in the tree already says this
            conditions.remove(f.variable(parent.getFeatureName()));
        }
        if (conditions.contains(f.falsum())) {
            // It is an error if another symbol selects it
            addConstraint(fm, self.negate());
            return;
        }
        Formula defaultIsOn = KconfigModules.valueWithoutUser(symbol, graph, f);
        if (visible.type() == FType.FALSE && conditions.isEmpty() && defaultIsOn.type() == FType.TRUE) {
            move(feature, parent, GroupType.MANDATORY, fm);
            return;
        }
        Formula parentIsThere = isAlwaysThere(parent) ? f.verum() : f.variable(parent.getFeatureName());
        Formula value = f.or(f.and(parentIsThere, f.and(conditions), defaultIsOn), selectedBy(symbol, graph, f));
        addConstraint(fm, f.implication(visible.negate(), f.equivalence(self, value)));
    }

    /** Returns when one of the other symbols selects this symbol. */
    static Formula selectedBy(KconfigNode symbol, KconfigGraph graph, FormulaFactory f) {
        List<Formula> selecting = new ArrayList<>();
        for (KconfigNode other : graph.nodes().values()) {
            graph.dependencies().get(other).stream()
                    .filter(MutablePair::getRight)
                    .flatMap(d -> KconfigExpressions.splitSelects(d.getLeft()).stream())
                    .filter(s -> s.symbol().name().equals(symbol.getName()))
                    .forEach(s -> selecting.add(f.and(f.variable(other.getName()), f.importFormula(s.condition()))));
        }
        return f.or(selecting);
    }

    private static void addConstraint(FeatureModel fm, Formula formula) {
        TraVarTUtils.addOwnConstraint(fm, KconfigNumbersAndTexts.toConstraint(formula));
    }

    /**
     * The way back: reads the <code>depends on</code> of the menus and choices that
     * are only stored in an equivalence.
     */
    static void readFrom(FeatureModel fm, KconfigGraph graph, FormulaFactory f) {
        for (EquivalenceConstraint constraint : KconfigNumbersAndTexts.withoutValues(fm, graph).stream()
                .filter(EquivalenceConstraint.class::isInstance)
                .map(EquivalenceConstraint.class::cast)
                .toList()) {
            Formula left = KconfigNumbersAndTexts.toFormula(constraint.getLeft(), graph, f);
            if (!(left instanceof Variable name)
                    || !isDecidedByConditions(graph.nodes().get(name.name()))
                    || !conditions(graph.nodes().get(name.name()), graph, f).isEmpty()) {
                continue;
            }
            KconfigNode node = graph.nodes().get(name.name());
            Formula condition = KconfigNumbersAndTexts.toFormula(constraint.getRight(), graph, f);
            Feature parent = TraVarTUtils.getFeature(fm, node.getName()).getParentFeature();
            if (!condition.equals(generalCondition(node, parent, graph, f))) {
                graph.dependencies().put(node, MutablePair.of(condition, false));
            }
        }
    }

    /** The <code>depends on</code> lines of a node. */
    static List<Formula> conditions(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        return graph.dependencies().get(node).stream()
                .filter(d -> !d.getRight())
                .map(d -> f.importFormula(d.getLeft()))
                .distinct()
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** The conditions that are not a <code>depends on</code>: its parent, its symbols and its prompt. */
    private static Formula generalCondition(KconfigNode node, Feature parent, KconfigGraph graph, FormulaFactory f) {
        Formula parentIsThere = isAlwaysThere(parent) ? f.verum() : f.variable(parent.getFeatureName());
        return f.and(parentIsThere, conditionOfSymbols(node, graph, f), hasPromptOrValue(node, graph, f));
    }

    private static Formula hasPromptOrValue(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        return KconfigValueNode.isNumberOrText(node)
                ? KconfigNumbersAndTexts.hasValue(node, graph, f)
                : KconfigPromptConditions.read(node, graph, f);
    }

    private static boolean isAlwaysThere(Feature feature) {
        return feature.getParentFeature() == null
                || feature.getParentGroup().GROUPTYPE == GroupType.MANDATORY
                        && isAlwaysThere(feature.getParentFeature());
    }

    /**
     * A choice is empty if the conditions of all its symbols are not met. A symbol
     * that depends on another symbol of the same choice does not count, because it
     * cannot be the first one.
     */
    private static Formula conditionOfSymbols(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        if (!(node instanceof KconfigChoice choice) || choice.getContents().isEmpty()) {
            return f.verum();
        }
        Set<String> names =
                choice.getContents().stream().map(KconfigNode::getName).collect(Collectors.toSet());
        List<Formula> alternatives = choice.getContents().stream()
                .filter(s -> s.getPrompt() != null)
                .map(s -> f.and(
                        KconfigModules.at(KconfigModules.Level.MODULE, f.and(conditions(s, graph, f)), graph),
                        KconfigPromptConditions.read(s, graph, f)))
                .filter(c -> c.variables().stream().noneMatch(v -> names.contains(v.name())))
                .toList();
        return f.or(alternatives);
    }
}
