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

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.vill.model.Feature;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.commons.lang3.tuple.MutablePair;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;

/**
 * Stores the conditions of the <code>if</code> blocks around a Kconfig element in
 * the attribute <code>ifBlock</code> of a UVL feature, for example <code>ifBlock
 * 'A; !B'</code> for the block <code>!B</code> inside the block <code>A</code>.
 * <p>
 * The conditions are also dependencies of the element. The attribute is only
 * needed for the round trip, to write the blocks again.
 */
public final class KconfigIfBlocks {

    public static final String ATTRIBUTE = "ifBlock";

    private KconfigIfBlocks() {}

    /** Writes the <code>if</code> blocks around a node to its feature. */
    public static void addToFeature(final KconfigNode node, final Feature feature) {
        if (!node.getIfBlocks().isEmpty()) {
            TraVarTUtils.addAttribute(
                    feature,
                    ATTRIBUTE,
                    KconfigPrompts.toUvlText(String.join(KconfigDefaults.SEPARATOR, node.getIfBlocks())));
        }
    }

    /** Reads the <code>if</code> blocks from a feature. */
    public static void addToNode(final Feature feature, final KconfigNode node) {
        if (TraVarTUtils.getAttributeValue(feature, ATTRIBUTE) instanceof String text) {
            node.setIfBlocks(KconfigDefaults.split(text));
        }
    }

    /**
     * Finds the dependencies that the <code>if</code> blocks do not express.
     *
     * @return the other dependencies, or empty if a condition is not a dependency of
     *         the node, for example because the feature model was changed. Then the
     *         blocks must not be written.
     */
    public static Optional<List<MutablePair<Formula, Boolean>>> otherDependencies(
            final KconfigNode node, final List<MutablePair<Formula, Boolean>> dependencies) {
        List<MutablePair<Formula, Boolean>> others = new ArrayList<>(dependencies);
        FormulaFactory f = KconfigExpressions.createFactory();
        for (String block : node.getIfBlocks()) {
            Formula condition = KconfigExpressions.readCondition(block, f);
            Optional<MutablePair<Formula, Boolean>> dependency = others.stream()
                    .filter(d -> !d.getRight() && f.importFormula(d.getLeft()).equals(condition))
                    .findFirst();
            if (dependency.isEmpty()) {
                return Optional.empty();
            }
            others.remove(dependency.get());
        }
        return Optional.of(others);
    }
}
