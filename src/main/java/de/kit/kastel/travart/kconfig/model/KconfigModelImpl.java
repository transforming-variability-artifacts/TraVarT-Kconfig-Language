/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kaan Berk Yaman
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.model;

import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.apache.commons.collections4.multimap.ArrayListValuedHashMap;
import org.apache.commons.lang3.tuple.MutablePair;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;

/** Stores a Kconfig model as a graph. */
public final class KconfigModelImpl implements KconfigModel {

    public static final String DEFAULT_NAME = "Kconfig";
    private final String factoryId;
    private String sourceFile;
    private String name;
    private String mainMenu;

    private final KconfigGraph graph;

    // FIXME Perhaps we should initialize KconfigGraphs exclusively over models?
    /** Creates a model with an existing graph. */
    public KconfigModelImpl(final String factoryId, final String name, final KconfigGraph existingGraph) {
        this.factoryId = Objects.requireNonNull(factoryId);
        this.name = Objects.requireNonNull(name);
        this.graph = existingGraph;
    }

    public KconfigModelImpl(final String factoryId) {
        this(factoryId, DEFAULT_NAME);
    }

    /** Creates an empty model. */
    public KconfigModelImpl(final String factoryId, final String name) {
        this.factoryId = Objects.requireNonNull(factoryId);
        this.name = Objects.requireNonNull(name);
        this.graph = new KconfigGraph(new LinkedHashMap<>(), new ArrayListValuedHashMap<>());
    }

    @Override
    public KconfigNode get(final String name) {
        for (KconfigNode node : getNodes()) {
            if (node.getName().equals(name)) {
                return node;
            }
        }
        return null;
    }

    @Override
    public void add(final KconfigNode node) {
        graph.nodes().put(node.getName(), node);
    }

    @Override
    public void addDependency(final KconfigNode source, final KconfigNode target, boolean reverse) {
        FormulaFactory f = KconfigExpressions.createFactory();
        graph.dependencies().put(source, MutablePair.of(f.variable(target.getName()), reverse));
    }

    public void addDependency(final KconfigNode source, final Formula exp, boolean reverse) {
        graph.dependencies().put(source, MutablePair.of(exp, reverse));
    }

    @Override
    public void addDependencies(final KconfigNode source, final Collection<KconfigNode> target, boolean reverse) {
        for (KconfigNode node : target) {
            addDependency(source, node, reverse);
        }
    }

    @Override
    public void addAll(final Collection<KconfigNode> nodes) {
        for (KconfigNode node : nodes) {
            this.graph.nodes().put(node.getName(), node);
        }
    }

    @Override
    public void addAll(final KconfigGraph graph) {
        this.graph.nodes().putAll(graph.nodes());
        this.graph.dependencies().putAll(graph.dependencies());
    }

    @Override
    public boolean remove(final KconfigNode node) {
        KconfigNode prev = graph.nodes().remove(node.getName());
        if (Objects.nonNull(prev)) {
            // Assuming that the graph contains no cycles
            graph.dependencies().remove(prev);
            // Should always return true...
            return prev.equals(node);
        }
        return false;
    }

    @Override
    public void clear() {
        graph.nodes().clear();
        graph.dependencies().clear();
    }

    @Override
    public int size() {
        return graph.nodes().size();
    }

    @Override
    public Collection<String> getNodeNames() {
        return graph.nodes().keySet();
    }

    @Override
    public Collection<KconfigNode> getNodes() {
        return graph.nodes().values();
    }

    @Override
    public Map<KconfigNode, Collection<MutablePair<Formula, Boolean>>> getDependencies() {
        return graph.dependencies().asMap();
    }

    @Override
    public boolean contains(final KconfigNode node) {
        return graph.nodes().containsKey(node.getName());
    }

    @Override
    public boolean containsAll(final Collection<KconfigNode> nodes) {
        for (KconfigNode node : nodes) {
            if (!this.graph.nodes().containsKey(node.getId())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean containsAll(final Map<KconfigNode, Collection<MutablePair<Formula, Boolean>>> dependencies) {
        for (Map.Entry<KconfigNode, Collection<MutablePair<Formula, Boolean>>> dependency : dependencies.entrySet()) {
            if (!this.graph.dependencies().containsMapping(dependency.getKey(), dependency.getValue())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String getFactoryId() {
        return factoryId;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getMainMenu() {
        return mainMenu;
    }

    @Override
    public void setMainMenu(final String mainMenu) {
        this.mainMenu = mainMenu;
    }

    @Override
    public String getSourceFile() {
        return sourceFile;
    }

    @Override
    public boolean isValid() {
        return false;
    }

    @Override
    public void setName(final String name) {
        this.name = name;
    }

    @Override
    public void setSourceFile(final String sourceFile) {
        this.sourceFile = sourceFile;
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof KconfigModelImpl other)) {
            return false;
        }
        if (!name.equals(other.name)
                || size() != other.size()
                || !containsAll(other.getNodes())
                || !containsAll(other.getDependencies())) {
            return false;
        }
        return true;
    }

    @Override
    public int hashCode() {
        int hash = 0;
        for (KconfigNode node : getNodes()) {
            hash += node.hashCode();
        }
        return hash * 14851;
    }

    @Override
    public void removeDependency(KconfigNode source, KconfigNode target) {
        this.graph.dependencies().removeMapping(source, target);
    }

    @Override
    public void removeDependencies(KconfigNode source) {
        this.graph.dependencies().remove(source);
    }

    @Override
    public KconfigGraph getInnerGraph() {
        return graph;
    }

    @Override
    public boolean isConfigured() {
        return graph.nodes().values().stream().allMatch(KconfigNode::isConfigured);
    }

    @Override
    public void setConfigured(boolean selected) {
        graph.nodes().values().stream().forEach(e -> e.setConfigured(selected));
    }
}
