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

import at.jku.cps.travart.core.common.IConfigurable;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import java.util.List;
import java.util.stream.Stream;

/** An element of a Kconfig model: a symbol, a choice or a menu. */
public abstract class KconfigNode implements IConfigurable {

    // TODO Remove immutable attribute and close() method
    private boolean immutable = false;
    private String name;
    /** Text shown to the user, null if the user cannot see the node. */
    private String prompt;
    /** The condition of the prompt as written in Kconfig, null if the prompt is always shown. */
    private String promptCondition;
    /** The default values as written in Kconfig, for example "y if A". The first one that applies is used. */
    private List<String> defaults = List.of();
    /** The conditions of the <code>if</code> blocks around the node, the outer one first. */
    private List<String> ifBlocks = List.of();

    private List<String> implied = List.of();
    private List<KconfigMetadata> metadata = List.of();
    private KconfigMenuNode enclosingNode; // TODO How to model menuconfig value nodes?

    protected KconfigNode() {
        this.enclosingNode = null;
    }

    protected KconfigNode(String name) {
        this.name = name;
        this.enclosingNode = null;
    }

    protected KconfigNode(String name, KconfigMenuNode enclosing) {
        this.name = name;
        this.enclosingNode = enclosing;
    }

    public void setEnclosingNode(KconfigMenuNode enclosingNode) {
        this.enclosingNode = enclosingNode;
    }

    public KconfigNode getEnclosingNode() {
        return enclosingNode;
    }

    /**
     * Returns the text that Kconfig shows to the user.
     *
     * @return the prompt, or null if the node has none. The user cannot choose
     *         such a node.
     */
    public String getPrompt() {
        return prompt;
    }

    public void setPrompt(String prompt) {
        this.prompt = prompt;
    }

    /**
     * Returns the condition of the prompt, for example "A &amp;&amp; !B". The user
     * can choose the node only if it is met.
     *
     * @return the condition, or null if there is none
     */
    public String getPromptCondition() {
        return promptCondition;
    }

    public void setPromptCondition(String promptCondition) {
        this.promptCondition = promptCondition;
    }

    /**
     * Returns the default values in their order, for example "y if A". They decide
     * the value of a symbol that the user cannot choose.
     */
    public List<String> getDefaults() {
        return defaults;
    }

    public void setDefaults(List<String> defaults) {
        this.defaults = List.copyOf(defaults);
    }

    /**
     * Returns the symbols of the <code>imply</code> lines, for example
     * <code>A if B</code>. They only suggest a value, so they are not dependencies.
     */
    public List<String> getImplied() {
        return implied;
    }

    public void setImplied(List<String> implied) {
        this.implied = List.copyOf(implied);
    }

    /**
     * Returns the conditions of the <code>if</code> blocks around the node, the outer
     * one first. Blocks outside of its menu or choice are not included. Each
     * condition is also a dependency of the node, so this is only needed to write the
     * blocks again.
     */
    public List<String> getIfBlocks() {
        return ifBlocks;
    }

    public void setIfBlocks(List<String> ifBlocks) {
        this.ifBlocks = List.copyOf(ifBlocks);
    }

    /** Returns how the node was created from a model that was written in UVL. Most nodes have no metadata. */
    public List<KconfigMetadata> getMetadata() {
        return metadata;
    }

    public void setMetadata(List<KconfigMetadata> metadata) {
        this.metadata = List.copyOf(metadata);
    }

    public void addMetadata(KconfigMetadata metadata) {
        this.metadata =
                Stream.concat(this.metadata.stream(), Stream.of(metadata)).toList();
    }

    /** Closes the node. Its name cannot be changed afterwards. */
    // TODO Move this method to an interface "Closable"
    public void close() {
        if (immutable) {
            throw new UnsupportedOperationException("This instance has already been consummated!");
        }
        this.immutable = true;
    }

    public String getId() {
        return getName();
    }

    @Override
    public String getName() {
        return name;
    }

    /** Changes the name. This is not possible when the node is closed. */
    public void setName(String name) {
        if (immutable) {
            throw new UnsupportedOperationException("This instance has already been consummated!");
        }
        this.name = name;
    }

    @Override
    public boolean equals(Object o) {
        // Two config symbols cannot have the same name
        // This should cause a mismatch regardless of the symbol type
        return o instanceof KconfigNode && this.name.equals(((KconfigNode) o).getName());
    }

    @Override
    public int hashCode() {
        return this.name.hashCode();
    }
}
