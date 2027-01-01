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
import java.util.List;
import java.util.Objects;

/** A symbol with the type <code>int</code>. */
public class KconfigIntNode extends KconfigValueNode<Integer> {

    private List<String> ranges = List.of();

    public KconfigIntNode(String nodeName, KconfigMenuNode enclosingNode) {
        super(nodeName, enclosingNode);
    }

    /** The <code>range</code> lines, for example <code>1 100 if A</code>. */
    public List<String> getRanges() {
        return ranges;
    }

    public void setRanges(final List<String> ranges) {
        this.ranges = List.copyOf(ranges);
    }

    @Override
    public boolean isConfigured() {
        return Objects.nonNull(getValue());
    }

    @Override
    public void setConfigured(boolean selected) {
        if (selected) {
            if (!this.isConfigured()) {
                setValue(0);
            }
        } else {
            setValue(null);
        }
    }
}
