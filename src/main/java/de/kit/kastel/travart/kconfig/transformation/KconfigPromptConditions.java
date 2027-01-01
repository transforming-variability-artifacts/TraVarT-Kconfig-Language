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
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigComparison;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.vill.model.FeatureModel;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.EquivalenceConstraint;
import de.vill.model.constraint.ImplicationConstraint;
import de.vill.model.constraint.ParenthesisConstraint;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Variable;

/**
 * Evaluates the condition of a prompt, for example <code>bool "Text" if A</code>.
 * As long as it is not met, the user cannot choose the symbol.
 */
public final class KconfigPromptConditions {

    private KconfigPromptConditions() {}

    /**
     * Finds the constraints that only repeat the conditions of the prompts. They are
     * not needed in Kconfig.
     */
    public static Set<Constraint> findConstraints(FeatureModel fm, KconfigGraph graph, FormulaFactory f) {
        Set<Constraint> result = Collections.newSetFromMap(new IdentityHashMap<>());
        // They are at the end, a "depends on" or "select" can look the same
        List<Constraint> constraints =
                KconfigNumbersAndTexts.withoutValues(fm, graph).reversed();
        for (KconfigNode node : graph.nodes().values()) {
            boolean isNeverVisible = graph.dependencies().get(node).stream()
                    .anyMatch(d -> d.getLeft().type() == FType.FALSE);
            if (!KconfigValueNode.canBeSelected(node)
                    || node.getPrompt() == null
                    || isNeverVisible
                    || readOriginal(node, graph, f).type() == FType.TRUE) {
                continue;
            }
            Formula notVisible = read(node, graph, f).negate();
            constraints.stream()
                    .filter(c -> c instanceof ImplicationConstraint i
                            && notVisible.equals(KconfigNumbersAndTexts.toFormula(i.getLeft(), graph, f))
                            && decidesOnly(f.variable(node.getName()), i.getRight(), graph, f))
                    .findFirst()
                    .ifPresent(result::add);
        }
        return result;
    }

    private static boolean decidesOnly(Variable symbol, Constraint constraint, KconfigGraph graph, FormulaFactory f) {
        return switch (constraint) {
            case ParenthesisConstraint inner -> decidesOnly(symbol, inner.getContent(), graph, f);
            // The other side can be a single symbol too, so the order is important
            case EquivalenceConstraint e -> symbol.equals(KconfigNumbersAndTexts.toFormula(e.getLeft(), graph, f));
            default -> {
                Formula value = KconfigNumbersAndTexts.toFormula(constraint, graph, f);
                yield value.equals(symbol) || value.equals(symbol.negate());
            }
        };
    }

    /** Returns when the prompt is shown, without the <code>depends on</code> lines. */
    public static Formula read(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        return KconfigModules.at(KconfigModules.Level.MODULE, readOriginal(node, graph, f), graph);
    }

    /**
     * Returns the condition as it is written in the file, without a separate value for
     * <code>m</code>. It also contains the <code>visible if</code> lines of the menus
     * around the node.
     */
    static Formula readOriginal(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        List<String> conditions = new ArrayList<>();
        if (node.getPromptCondition() != null) {
            conditions.add(node.getPromptCondition());
        }
        boolean canHavePrompt = node instanceof KconfigValueNode || node instanceof KconfigChoice;
        // The symbols of a choice are only there if the choice is visible
        if (canHavePrompt && !(node.getEnclosingNode() instanceof KconfigChoice)) {
            for (KconfigNode around = node.getEnclosingNode(); around != null; around = around.getEnclosingNode()) {
                if (around instanceof KconfigMenuNode menu) {
                    conditions.addAll(menu.getVisibleIf());
                }
            }
        }
        return f.and(conditions.stream()
                .map(c -> resolve(KconfigExpressions.readCondition(c, f), graph, f))
                .toList());
    }

    /**
     * Returns when a condition has the value <code>m</code> or <code>y</code>. Kconfig
     * uses the value n for symbols that are not defined. Comparisons are replaced too.
     */
    public static Formula withoutUndefined(Formula formula, KconfigGraph graph, FormulaFactory f) {
        return KconfigModules.at(KconfigModules.Level.MODULE, resolve(formula, graph, f), graph);
    }

    /** The constant <code>m</code> and comparisons with tristate symbols stay as they are. */
    static Formula resolve(Formula formula, KconfigGraph graph, FormulaFactory f) {
        Formula result = KconfigComparison.resolve(formula, graph);
        for (Variable name : result.variables()) {
            if (KconfigComparison.of(name).isEmpty()
                    && !KconfigExpressions.MODULE.equals(name.name())
                    && !KconfigValueNode.canBeSelected(graph.nodes().get(name.name()))) {
                result = result.substitute(name, f.falsum());
            }
        }
        return result;
    }
}
