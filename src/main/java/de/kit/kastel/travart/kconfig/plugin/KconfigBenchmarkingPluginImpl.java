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

import java.util.Collections;
import java.util.List;

import org.pf4j.Extension;

import at.jku.cps.travart.core.common.IBenchmarkingPlugin;
import at.jku.cps.travart.core.common.IDeserializer;
import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.common.ISerializer;
import at.jku.cps.travart.core.common.IStatistics;
import at.jku.cps.travart.core.transformation.AbstractBenchmarkingTransformer;
import de.kit.kastel.travart.kconfig.KconfigModelStatistics;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.KconfigModelTransformer;

@Extension
public class KconfigBenchmarkingPluginImpl implements IBenchmarkingPlugin<KconfigModel> {

	public static final String ID = "kconfig-benchmarking-plugin";

	/*
	@Override
	public IModelTransformer<KconfigModel> getTransformer() {
		return new KconfigModelTransformer();
	}
	*/

	@Override
	public IDeserializer<KconfigModel> getDeserializer() {
		return new KconfigModelDeserializer();
	}

	@Override
	public IStatistics<KconfigModel> getStatistics() {
		// Proxy to singleton
		return KconfigModelStatistics.getInstance();
	}

	@Override
	public ISerializer<KconfigModel> getSerializer() {
		return new KconfigModelSerializer();
	}

	@Override
	public String getName() {
		return "Kconfig";
	}

	@Override
	public String getVersion() {
		return "0.1.0-SNAPSHOT";
	}

	@Override
	public String getId() {
		return ID;
	}

	@Override
	public List<String> getSupportedFileExtensions() {
		return Collections.unmodifiableList(List.of(KconfigFormat.FILE_EXTENSION));
	}

	@Override
	public String getAbbreviation() {
		return KconfigFormat.LANGUAGE_NAME;
	}

	@Override
	public AbstractBenchmarkingTransformer<KconfigModel> getBenchmarkingTransformer() {
		return new KconfigModelTransformer();
	}
}
