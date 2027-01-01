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
package de.kit.kastel.travart.kconfig.plugin;

import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

/** The entry point of the plugin, which is loaded by the plugin library PF4J. */
public class KconfigPlugin extends Plugin {
    public KconfigPlugin(final PluginWrapper wrapper) {
        super(wrapper);
    }
}
