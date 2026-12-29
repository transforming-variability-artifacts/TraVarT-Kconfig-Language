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

import java.util.ArrayList;
import java.util.List;

import org.apache.commons.collections4.ListUtils;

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
	public static final String IMPLY_ATTRIBUTE = "imply";

	static final String SEPARATOR = "; ";

	private KconfigDefaults() {
	}

	public static void addToFeature(final KconfigNode node, final Feature feature) {
		if (!node.getDefaults().isEmpty()) {
			TraVarTUtils.addAttribute(feature, DEFAULT_ATTRIBUTE,
					KconfigPrompts.toUvlText(String.join(SEPARATOR, node.getDefaults())));
		}
		if (!node.getImplied().isEmpty()) {
			TraVarTUtils.addAttribute(feature, IMPLY_ATTRIBUTE,
					KconfigPrompts.toUvlText(String.join(SEPARATOR, node.getImplied())));
		}
	}

	/** Reads the <code>imply</code> lines, which suggest a value for other symbols. */
	public static List<String> impliedFromFeature(final Feature feature) {
		return TraVarTUtils.getAttributeValue(feature, IMPLY_ATTRIBUTE) instanceof String text ? split(text) : List.of();
	}

	public static List<String> fromFeature(final Feature feature) {
		return TraVarTUtils.getAttributeValue(feature, DEFAULT_ATTRIBUTE) instanceof String text
				? split(text)
				: List.of();
	}

	/** Adds the default values of one feature to another one. */
	public static void move(final Feature from, final Feature to) {
		List<String> values = ListUtils.union(fromFeature(to), fromFeature(from));
		if (!fromFeature(from).isEmpty()) {
			TraVarTUtils.addAttribute(to, DEFAULT_ATTRIBUTE, String.join(SEPARATOR, values));
		}
	}

	/** A text in quotes can contain the separator too. */
	static List<String> split(final String text) {
		List<String> result = new ArrayList<>();
		boolean isInQuotes = false;
		int start = 0;
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) == '\\') {
				i++;
			} else if (text.charAt(i) == '"') {
				isInQuotes = !isInQuotes;
			} else if (!isInQuotes && text.startsWith(SEPARATOR, i)) {
				result.add(text.substring(start, i));
				start = i + SEPARATOR.length();
			}
		}
		result.add(text.substring(start));
		return result;
	}
}
