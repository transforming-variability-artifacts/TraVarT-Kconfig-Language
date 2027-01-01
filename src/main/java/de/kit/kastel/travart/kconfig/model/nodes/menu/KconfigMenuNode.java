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
package de.kit.kastel.travart.kconfig.model.nodes.menu;

import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.apache.commons.collections4.ListValuedMap;
import org.apache.commons.collections4.multimap.ArrayListValuedHashMap;
import org.apache.commons.lang3.tuple.MutablePair;
import org.logicng.formulas.Formula;

/** A menu with other nodes in it. */
public class KconfigMenuNode extends KconfigNode {

    /** In the order of their definition. */
    private final Set<KconfigNode> contents = new LinkedHashSet<>();

    /** The conditions of the <code>visible if</code> lines. */
    private List<String> visibleIf = List.of();

    public KconfigMenuNode(String nodeName, KconfigMenuNode enclosingNode) {
        super(nodeName, enclosingNode);
    }

    @Override
    public boolean isConfigured() {
        // Cannot be selected; menu nodes are, by default, abstract
        return false;
    }

    @Override
    public void setConfigured(boolean selected) {
        // Cannot be selected; menu nodes are, by default, abstract
    }

    /**
     * Returns when the prompts in this menu are shown. All of these conditions have to
     * be met, but they do not hide the menu itself.
     */
    public List<String> getVisibleIf() {
        return visibleIf;
    }

    public void setVisibleIf(List<String> visibleIf) {
        this.visibleIf = List.copyOf(visibleIf);
    }

    /**
     * Adds a node that is defined directly in this menu.
     */
    public void addContent(KconfigNode node) {
        contents.add(Objects.requireNonNull(node));
    }

    /** Has to be called after nodes in this menu got a new name, because the set finds them by name. */
    public void updateContents() {
        List<KconfigNode> nodes = new ArrayList<>(contents);
        contents.clear();
        contents.addAll(nodes);
    }

    /**
     * Returns the nodes that are defined directly in this menu. Use
     * {@link #addContent(KconfigNode)} to add a node.
     */
    public Set<KconfigNode> getContents() {
        return Collections.unmodifiableSet(contents);
    }

    /** Returns the nodes that are defined directly in this menu, and their dependencies. */
    public KconfigGraph getSubgraph(final KconfigModel model) {
        assert model.contains(this);
        ListValuedMap<KconfigNode, MutablePair<Formula, Boolean>> dependencies = new ArrayListValuedHashMap<>();
        Map<String, KconfigNode> nodeMap = new LinkedHashMap<>();
        for (KconfigNode child : this.getContents()) {
            dependencies.putAll(child, model.getInnerGraph().dependencies().get(child));
        }
        for (KconfigNode child : this.getContents()) {
            nodeMap.put(child.getName(), child);
            assert model.contains(child) && model.getNodeNames().contains(child.getName());
        }
        return new KconfigGraph(nodeMap, dependencies);
    }
}
