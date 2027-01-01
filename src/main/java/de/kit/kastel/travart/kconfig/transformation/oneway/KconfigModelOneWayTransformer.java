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
package de.kit.kastel.travart.kconfig.transformation.oneway;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.common.ITransformationObserver;
import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelTwoWayGraphTransformer;
import de.vill.model.FeatureModel;

/** Transforms Kconfig models to UVL and back with the strategy ONE_WAY. */
public class KconfigModelOneWayTransformer implements IModelTransformer<KconfigModel> {

    private final String nameReplacement;

    public KconfigModelOneWayTransformer() {
        this(KconfigNames.DEFAULT_REPLACEMENT);
    }

    /** @param nameReplacement replaces every character of a UVL name that is not allowed in Kconfig */
    public KconfigModelOneWayTransformer(final String nameReplacement) {
        this.nameReplacement = KconfigNames.checkReplacement(nameReplacement);
    }

    @Override
    public FeatureModel transform(
            final KconfigModel model, final String modelName, final STRATEGY level, boolean intermediate)
            throws NotSupportedVariabilityTypeException {
        // Bootstrap partial two-way transformation, identical to one-way transformation
        return KconfigModelTwoWayGraphTransformer.processGraph(model, false);
    }

    @Override
    public KconfigModel transform(
            final FeatureModel model, final String modelName, final STRATEGY level, boolean intermediate)
            throws NotSupportedVariabilityTypeException {
        return new KconfigModelOneWayGraphTransformer(nameReplacement).processToGraph(model);
    }

    /** Uses the same rules and adds the metadata that ROUNDTRIP needs to restore the structure, see {@link KconfigMetadata}. */
    public KconfigModel transformWithMetadata(final FeatureModel model) {
        return new KconfigModelOneWayGraphTransformer(nameReplacement).processToGraph(model, true);
    }

    /** @param observer is told what happens during the transformation, or null */
    public KconfigModel transform(final FeatureModel model, final ITransformationObserver observer) {
        return new KconfigModelOneWayGraphTransformer(observer, nameReplacement).processToGraph(model);
    }
}
