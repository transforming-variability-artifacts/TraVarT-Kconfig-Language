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
package de.kit.kastel.travart.kconfig.model;

import java.util.Arrays;
import java.util.Optional;

/**
 * Tells how an element of a model that was written in UVL was transformed to
 * Kconfig, so that the way back can restore the structure. It is written as a
 * comment directly above the element, for example
 * <code># travart: alternative Engine</code>. Kconfig ignores it.
 *
 * @param kind    what the element is
 * @param feature the name of the feature that it belongs to, or null for the root
 */
public record KconfigMetadata(Kind kind, String feature) {

	/** The start of every comment with metadata. */
	public static final String PREFIX = "# travart: ";

	/** The meaning of an element. */
	public enum Kind {
		/** The symbol is the root feature. */
		ROOT("root"),
		/** The choice is only a helper for an alternative group. */
		ALTERNATIVE("alternative"),
		/** The choice is only a helper for a group with the cardinality [0..1]. */
		AT_MOST_ONE("[0..1]");

		private final String text;

		Kind(String text) {
			this.text = text;
		}
	}

	/** Returns nothing if the text is not valid. */
	public static Optional<KconfigMetadata> parse(final String text) {
		String[] parts = text.strip().split("\\s+");
		return Arrays.stream(Kind.values()).filter(k -> k.text.equals(parts[0]))
				.filter(k -> parts.length == (k == Kind.ROOT ? 1 : 2))
				.map(k -> new KconfigMetadata(k, k == Kind.ROOT ? null : parts[1])).findFirst();
	}

	/** Returns the text after {@link #PREFIX}. */
	@Override
	public String toString() {
		return feature == null ? kind.text : kind.text + " " + feature;
	}
}
