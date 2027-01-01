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
package de.kit.kastel.travart.kconfig.model.nodes.value;

import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;

/** A symbol with a value. */
public abstract class KconfigValueNode<T> extends KconfigNode {

    private T value;

    protected KconfigValueNode(String nodeName, KconfigMenuNode enclosingNode) {
        super(nodeName, enclosingNode);
    }

    /**
     * Returns whether the symbol has a number or text instead of <code>y</code>,
     * <code>m</code> or <code>n</code>. In a condition, such a symbol always counts
     * as <code>n</code>.
     */
    public static boolean isNumberOrText(final KconfigNode node) {
        return node instanceof KconfigIntNode || node instanceof KconfigStringNode;
    }

    /** Returns whether the user or another symbol can switch it on. */
    public static boolean canBeSelected(final KconfigNode node) {
        return node instanceof KconfigValueNode && !isNumberOrText(node);
    }

    public T getValue() {
        return value;
    }

    public void setValue(T value) {
        this.value = value;
    }
}
