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

import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;

/** A symbol with the type <code>bool</code>. */
public class KconfigBooleanNode extends KconfigValueNode<Boolean> {

    /** The line <code>modules</code>, or <code>option modules</code> before Linux 5.14. */
    private String modulesOption;

    public KconfigBooleanNode(String nodeName, KconfigMenuNode enclosingNode) {
        super(nodeName, enclosingNode);
    }

    /**
     * Returns the line that marks this symbol as the one that allows the value
     * <code>m</code>, or null.
     */
    public String getModulesOption() {
        return modulesOption;
    }

    public void setModulesOption(final String modulesOption) {
        this.modulesOption = modulesOption;
    }

    @Override
    public boolean isConfigured() {
        return getValue();
    }

    @Override
    public void setConfigured(boolean selected) {
        setValue(selected);
    }
}
