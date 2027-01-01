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

import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;

/** An integer whose value is written with the base 16. */
public class KconfigHexNode extends KconfigIntNode {

    public KconfigHexNode(String nodeName, KconfigMenuNode enclosingNode) {
        super(nodeName, enclosingNode);
    }
}
