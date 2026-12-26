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

import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.vill.model.Cardinality;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;

/**
 * The groups that stand for a choice. The line <code>optional</code> of a choice
 * lowers the bound of the group to zero:
 * <table>
 * <caption>Groups</caption>
 * <tr><th>Choice</th><th>normal</th><th>optional</th></tr>
 * <tr><td>bool</td><td>alternative</td><td>[0..1]</td></tr>
 * <tr><td>tristate</td><td>or</td><td>[0..n]</td></tr>
 * </table>
 */
public final class KconfigChoiceGroups {

	private KconfigChoiceGroups() {
	}

	/** Creates the group for the symbols of a choice. */
	public static Group create(final KconfigChoice choice) {
		boolean isBool = choice instanceof KconfigBooleanChoice;
		if (!choice.isOptional()) {
			return new Group(isBool ? GroupType.ALTERNATIVE : GroupType.OR);
		}
		Group group = new Group(GroupType.GROUP_CARDINALITY);
		// The UVL library cannot read the bound * yet
		group.setCardinality(new Cardinality(0, isBool ? 1 : Math.max(1, choice.getContents().size())));
		return group;
	}

	/** Returns whether this group has the cardinality [0..1]. */
	public static boolean isAtMostOne(final Group group) {
		return isOptional(group) && group.getCardinality().upper == 1;
	}

	/** Returns whether this group has the cardinality [0..n] for its n features. */
	public static boolean isAnyNumber(final Group group) {
		return isOptional(group) && group.getCardinality().upper >= group.getFeatures().size();
	}

	private static boolean isOptional(final Group group) {
		return group.GROUPTYPE == GroupType.GROUP_CARDINALITY && group.getCardinality().lower == 0;
	}
}
