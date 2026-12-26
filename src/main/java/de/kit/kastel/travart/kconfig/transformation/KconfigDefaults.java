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
package de.kit.kastel.travart.kconfig.transformation;

import java.util.List;
import java.util.regex.Pattern;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.vill.model.Feature;

/**
 * Stores the default values of a Kconfig symbol or choice in the attribute
 * <code>default</code> of a UVL feature and reads them back. The values keep the
 * Kconfig syntax, for example <code>default 'y if A; n'</code>.
 */
public final class KconfigDefaults {

	public static final String DEFAULT_ATTRIBUTE = "default";

	private static final String SEPARATOR = "; ";

	private KconfigDefaults() {
	}

	public static void addToFeature(final KconfigNode node, final Feature feature) {
		if (!node.getDefaults().isEmpty()) {
			TraVarTUtils.addAttribute(feature, DEFAULT_ATTRIBUTE,
					KconfigPrompts.toUvlText(String.join(SEPARATOR, node.getDefaults())));
		}
	}

	public static void removeFrom(final Feature feature) {
		feature.getAttributes().remove(DEFAULT_ATTRIBUTE);
	}

	public static List<String> fromFeature(final Feature feature) {
		return TraVarTUtils.getAttributeValue(feature, DEFAULT_ATTRIBUTE) instanceof String text
				? List.of(text.split(Pattern.quote(SEPARATOR)))
				: List.of();
	}
}
