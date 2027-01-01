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
package de.kit.kastel.travart.kconfig.transformation.roundtrip;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.vill.model.FeatureModel;

/**
 * Keeps everything that is needed to transform the result back. The way back to
 * Kconfig reverses the rules for models that came from Kconfig. A model that was
 * written in UVL is transformed with the rules of {@link KconfigModelOneWayTransformer},
 * so that it keeps its configurations.
 */
public class KconfigModelRoundtripTransformer implements IModelTransformer<KconfigModel> {

    private final String nameReplacement;

    public KconfigModelRoundtripTransformer() {
        this(KconfigNames.DEFAULT_REPLACEMENT);
    }

    /** @param nameReplacement replaces every character of a UVL name that is not allowed in Kconfig */
    public KconfigModelRoundtripTransformer(final String nameReplacement) {
        this.nameReplacement = KconfigNames.checkReplacement(nameReplacement);
    }

    @Override
    public FeatureModel transform(KconfigModel model, String modelName, STRATEGY level, boolean intermediate)
            throws NotSupportedVariabilityTypeException {
        return KconfigModelTwoWayGraphTransformer.processGraph(model, true);
    }

    @Override
    public KconfigModel transform(FeatureModel model, String modelName, STRATEGY level, boolean intermediate)
            throws NotSupportedVariabilityTypeException {
        if (KconfigModelTwoWayGraphTransformer.isFromKconfig(model)) {
            return KconfigModelTwoWayGraphTransformer.processToGraph(model, nameReplacement);
        }
        // The rules of the way back only fit to features that were created from Kconfig
        return new KconfigModelOneWayTransformer(nameReplacement).transformWithMetadata(model);
    }
}
