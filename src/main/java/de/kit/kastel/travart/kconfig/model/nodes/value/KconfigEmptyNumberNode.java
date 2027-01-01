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

import de.kit.kastel.travart.kconfig.model.KconfigNode;
import java.util.List;
import org.logicng.formulas.Formula;

/**
 * Not a symbol of the file. It stores the value that Kconfig uses for a number
 * when neither the user nor a default gives it one, and only exists while a
 * feature model is created.
 */
public final class KconfigEmptyNumberNode extends KconfigNode {

    /** One value, and when it is used. */
    public record Value(Formula condition, int number) {}

    private final List<Value> values;

    public KconfigEmptyNumberNode(final String name, final List<Value> values) {
        super(name);
        this.values = List.copyOf(values);
    }

    public List<Value> getValues() {
        return values;
    }

    @Override
    public boolean isConfigured() {
        throw new UnsupportedOperationException("This is not a symbol of the file");
    }

    @Override
    public void setConfigured(final boolean configured) {
        throw new UnsupportedOperationException("This is not a symbol of the file");
    }
}
