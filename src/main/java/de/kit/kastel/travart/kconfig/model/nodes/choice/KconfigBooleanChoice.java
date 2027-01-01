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

import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;

/** A choice with the type <code>bool</code>. Only one of its symbols can be <code>y</code>. */
public class KconfigBooleanChoice extends KconfigChoice {

    public KconfigBooleanChoice(String nodeName, KconfigMenuNode enclosingNode) {
        super(nodeName, enclosingNode);
    }
}
