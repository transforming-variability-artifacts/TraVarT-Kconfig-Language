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
package de.kit.kastel.travart.kconfig.io;

import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.parser.KconfigComparison;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions.Select;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.tuple.MutablePair;
import org.logicng.formulas.Formula;

/**
 * Finds elements that depend on each other. Kconfig does not accept such files.
 * An element depends on
 * <ul>
 * <li>all symbols in its <code>depends on</code> lines</li>
 * <li>the menu or choice around it</li>
 * <li>all symbols that select it, and the conditions of these lines</li>
 * </ul>
 * Conditions of prompts and default values are not checked.
 */
final class KconfigLoops {

    private final Map<String, Set<String>> dependencies = new HashMap<>();
    private final Set<String> finished = new HashSet<>();
    /** From the first element to the current one. */
    private final List<String> path = new ArrayList<>();

    private KconfigLoops(final KconfigGraph graph) {
        for (KconfigNode node : graph.nodes().values()) {
            if (node.getEnclosingNode() != null) {
                dependenciesOf(node.getName()).add(node.getEnclosingNode().getName());
            }
            for (MutablePair<Formula, Boolean> dependency : graph.dependencies().get(node)) {
                if (dependency.getRight()) {
                    KconfigExpressions.splitSelects(dependency.getLeft()).forEach(s -> addSelect(node, s));
                } else {
                    dependenciesOf(node.getName()).addAll(names(dependency.getLeft()));
                }
            }
        }
    }

    private void addSelect(KconfigNode node, Select select) {
        dependenciesOf(select.symbol().name()).add(node.getName());
        dependenciesOf(select.symbol().name()).addAll(names(select.condition()));
    }

    private Set<String> dependenciesOf(String name) {
        return dependencies.computeIfAbsent(name, n -> new HashSet<>());
    }

    private static Set<String> names(Formula condition) {
        return condition.variables().stream()
                .flatMap(v ->
                        KconfigComparison.of(v).map(c -> c.symbols().stream()).orElseGet(() -> Stream.of(v.name())))
                .collect(Collectors.toSet());
    }

    /** @throws IllegalStateException if elements depend on each other */
    static void check(final KconfigGraph graph) {
        KconfigLoops loops = new KconfigLoops(graph);
        graph.nodes().keySet().stream().sorted().forEach(loops::visit);
    }

    private void visit(String name) {
        if (path.contains(name)) {
            throw new IllegalStateException("Dependency loop, Kconfig does not allow this: "
                    + String.join(" -> ", path.subList(path.indexOf(name), path.size())) + " -> " + name);
        }
        if (finished.contains(name)) {
            return;
        }
        path.add(name);
        dependencies.getOrDefault(name, Set.of()).forEach(this::visit);
        path.removeLast();
        finished.add(name);
    }
}
