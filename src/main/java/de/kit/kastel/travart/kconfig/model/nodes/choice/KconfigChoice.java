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
package de.kit.kastel.travart.kconfig.model.nodes.choice;

import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;

/**
 * A choice block. In contrast to a menu, it contains only symbols. A choice can
 * contain bool and tristate symbols at the same time.
 */
public abstract class KconfigChoice extends KconfigMenuNode {

    private boolean optional = false;
    private boolean named = false;

    protected KconfigChoice(String nodeName, KconfigMenuNode enclosingNode) {
        super(nodeName, enclosingNode);
    }

    /**
     * Returns whether the user can leave this choice empty. Otherwise one of the
     * symbols is always selected.
     */
    public boolean isOptional() {
        return optional;
    }

    public void setOptional(boolean optional) {
        this.optional = optional;
    }

    /**
     * Returns whether the name is written in the Kconfig file. Most choices do not
     * have one, and Linux does not allow it anymore. Then {@link #getName()} is only
     * used in the model.
     */
    public boolean isNamed() {
        return named;
    }

    public void setNamed(boolean named) {
        this.named = named;
    }

    /**
     * @throws IllegalArgumentException if the node is not a symbol
     */
    @Override
    public void addContent(KconfigNode node) {
        if (!KconfigValueNode.canBeSelected(node)) {
            throw new IllegalArgumentException("The choice " + getName() + " can only contain symbols: " + node);
        }
        super.addContent(node);
    }
    // TODO Should we override isSelected/setSelected?
}
