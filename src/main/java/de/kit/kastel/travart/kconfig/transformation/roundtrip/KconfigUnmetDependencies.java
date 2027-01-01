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

import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigModuleNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.transformation.KconfigModules;
import de.kit.kastel.travart.kconfig.transformation.KconfigPromptConditions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.logicng.datastructures.Tristate;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Variable;
import org.logicng.solvers.MiniSat;
import org.logicng.solvers.SATSolver;

/**
 * In Kconfig, <code>select</code> switches a symbol on even if its
 * <code>depends on</code> is not met. This is an error in the Kconfig file, Linux
 * reports it as "unmet direct dependencies". The feature model does not allow
 * such a configuration.
 */
public final class KconfigUnmetDependencies {

    private KconfigUnmetDependencies() {}

    /**
     * Finds the symbols for which this can happen.
     *
     * @param graph    the graph of {@link KconfigModules#addTo(KconfigGraph)}
     * @param original the graph with the conditions as they are written in the file
     * @return one text for each of them, with the conditions in the syntax of Kconfig
     */
    public static List<String> find(final KconfigGraph graph, final KconfigGraph original) {
        FormulaFactory f = new FormulaFactory();
        Map<KconfigNode, Formula> selected = new LinkedHashMap<>();
        SATSolver solver = MiniSat.miniSat(f);
        for (KconfigNode node : graph.nodes().values()) {
            Formula self = f.variable(node.getName());
            if (node instanceof KconfigModuleNode module) {
                solver.add(f.implication(
                        self, f.and(f.variable(module.getSymbol().getName()), KconfigModules.modules(graph, f))));
                continue;
            }
            if (node instanceof KconfigBooleanChoice choice) {
                solver.add(f.amo(choice.getContents().stream()
                        .map(c -> f.variable(c.getName()))
                        .toList()));
            }
            if (!KconfigValueNode.canBeSelected(node)) {
                continue;
            }
            // A select has no effect in a choice
            Formula isSelected = node.getEnclosingNode() instanceof KconfigChoice
                    ? f.falsum()
                    : withoutUndefined(KconfigContainerRules.selectedBy(node, graph, f), graph, f);
            if (isSelected.type() != FType.FALSE) {
                selected.put(node, isSelected);
                solver.add(f.implication(isSelected, self));
            }
            solver.add(f.implication(
                    self, f.or(isSelected, f.and(allConditions(node, graph, f), canBeOn(node, graph, f)))));
        }
        List<String> result = new ArrayList<>();
        selected.forEach((node, isSelected) -> {
            Formula isMet = allConditions(node, graph, f);
            Variable isUnmet = f.variable("unmet " + node.getName());
            solver.add(f.implication(isUnmet, f.and(isSelected, isMet.negate())));
            if (solver.sat(isUnmet) == Tristate.TRUE) {
                result.add(node.getName() + " depends on " + KconfigExpressions.write(allConditions(node, original, f))
                        + ", but is also selected by "
                        + KconfigExpressions.write(KconfigContainerRules.selectedBy(node, original, f)));
            }
        });
        return result;
    }

    /** The user or a default value can switch the symbol on. */
    private static Formula canBeOn(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        Formula visible = node.getPrompt() == null ? f.falsum() : KconfigPromptConditions.read(node, graph, f);
        // The default values are only a suggestion if the user can always choose
        return visible.type() == FType.TRUE ? visible : f.or(visible, KconfigModules.valueWithoutUser(node, graph, f));
    }

    /** The conditions of the node and of all menus and choices around it. */
    private static Formula allConditions(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        List<Formula> result = new ArrayList<>();
        for (KconfigNode current = node; current != null; current = current.getEnclosingNode()) {
            result.addAll(KconfigContainerRules.conditions(current, graph, f));
        }
        return withoutUndefined(f.and(result), graph, f);
    }

    private static Formula withoutUndefined(Formula formula, KconfigGraph graph, FormulaFactory f) {
        return KconfigPromptConditions.withoutUndefined(formula, graph, f);
    }
}
