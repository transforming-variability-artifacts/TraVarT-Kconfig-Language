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
import de.vill.model.Feature;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The groups that stand for a choice. The line <code>optional</code> of a choice
 * lowers the bound of the group to zero:
 * <table>
 * <caption>Groups</caption>
 * <tr><th>Choice</th><th>normal</th><th>optional</th></tr>
 * <tr><td>bool</td><td>alternative</td><td>[0..1]</td></tr>
 * <tr><td>tristate, without the symbol MODULES</td><td>alternative</td><td>[0..1]</td></tr>
 * <tr><td>tristate, with the symbol MODULES</td><td>[0..n]</td><td>[0..n]</td></tr>
 * </table>
 * If a tristate choice has the value <code>m</code>, any number of its symbols can
 * be <code>m</code>, also none of them. Without the symbol MODULES, it is the same
 * as a bool choice.
 */
public final class KconfigChoiceGroups {

    private static final Logger LOGGER = LogManager.getLogger();

    private KconfigChoiceGroups() {}

    /**
     * Creates the group for the symbols of a choice.
     *
     * @param isModuleAllowed whether the file defines the symbol MODULES
     */
    public static Group create(final KconfigChoice choice, final boolean isModuleAllowed) {
        boolean isAtMostOne = choice instanceof KconfigBooleanChoice || !isModuleAllowed;
        if (isAtMostOne && !choice.isOptional()) {
            return new Group(GroupType.ALTERNATIVE);
        }
        Group group = new Group(GroupType.GROUP_CARDINALITY);
        // The UVL library cannot read the bound * yet
        group.setCardinality(new Cardinality(
                0, isAtMostOne ? 1 : Math.max(1, choice.getContents().size())));
        return group;
    }

    /** Kconfig cannot create several copies of a symbol, for example for <code>A cardinality [1..3]</code>. */
    public static void warnAboutCopies(final Feature feature) {
        Cardinality cardinality = feature.getCardinality();
        if (cardinality != null && !cardinality.equals(Cardinality.getStandardFeatureCardinality())) {
            LOGGER.warn(
                    "Kconfig has no copies of a symbol, the cardinality {} of {} is lost",
                    cardinality,
                    feature.getFeatureName());
        }
        feature.getChildren().forEach(g -> g.getFeatures().forEach(KconfigChoiceGroups::warnAboutCopies));
    }

    /** Returns whether this group is alternative, or has the same meaning. */
    public static boolean isExactlyOne(final Group group) {
        return group.GROUPTYPE == GroupType.ALTERNATIVE
                || group.GROUPTYPE == GroupType.GROUP_CARDINALITY
                        && group.getCardinality().lower == 1
                        && group.getCardinality().upper == 1;
    }

    /** Returns whether this group has a cardinality that a choice cannot express, for example [1..2]. */
    public static boolean isOtherCardinality(final Group group) {
        return group.GROUPTYPE == GroupType.GROUP_CARDINALITY && !isAtMostOne(group) && !isExactlyOne(group);
    }

    /** Returns whether this group has the cardinality [0..1]. */
    public static boolean isAtMostOne(final Group group) {
        return isOptional(group) && group.getCardinality().upper == 1;
    }

    /** Returns whether this group has the cardinality [0..n] for its n features. */
    public static boolean isAnyNumber(final Group group) {
        return isOptional(group)
                && group.getCardinality().upper >= group.getFeatures().size();
    }

    private static boolean isOptional(final Group group) {
        return group.GROUPTYPE == GroupType.GROUP_CARDINALITY && group.getCardinality().lower == 0;
    }
}
