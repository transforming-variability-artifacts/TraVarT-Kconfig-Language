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
package de.kit.kastel.travart.kconfig.model.nodes.value;

/**
 * Not a symbol of the file. It stands for the value <code>m</code> of a tristate
 * symbol, and only exists while a feature model is created.
 */
public final class KconfigModuleNode extends KconfigBooleanNode {

    private final KconfigTristateNode symbol;

    public KconfigModuleNode(final String name, final KconfigTristateNode symbol) {
        super(name, null);
        this.symbol = symbol;
    }

    public KconfigTristateNode getSymbol() {
        return symbol;
    }
}
