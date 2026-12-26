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
package de.kit.kastel.travart.kconfig.io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import org.antlr.runtime.tree.CommonTree;

import at.jku.cps.travart.core.common.Format;
import at.jku.cps.travart.core.common.IDeserializer;
import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import de.kit.kastel.travart.kconfig.factory.impl.KconfigModelFactory;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigModelImpl;
import de.kit.kastel.travart.kconfig.parser.KconfigParserDispatcher;
import de.kit.kastel.travart.kconfig.parser.TreeProcessor;

public class KconfigModelDeserializer implements IDeserializer<KconfigModel> {

	private final KconfigModelFactory factory;

	public KconfigModelDeserializer() {
		factory = KconfigModelFactory.getInstance();
	}

	@Override
	public Iterable<String> fileExtensions() {
		return Collections.unmodifiableList(List.of(KconfigFormat.FILE_EXTENSION));
	}

	@Override
	public KconfigModel deserialize(String serial, Format format) throws NotSupportedVariabilityTypeException {
		KconfigModelImpl km = factory.create();
		KconfigParserDispatcher dispatcher = new KconfigParserDispatcher();
		// Might throw IOException
		try {
			CommonTree tree = dispatcher.parse(serial);
			// Process syntax tree to KconfigGraph
			TreeProcessor tp = new TreeProcessor();
			tp.processAST(tree, null, false);
			// Insert graph into wrapper object
			km.addAll(tp.getGraph());
			return km;
		} catch(IOException e) {
			throw new NotSupportedVariabilityTypeException(e);
		}
	}
	
	// TODO Find across-the-board for correctly setting modelName/modelPath etc.
	@Override
	public KconfigModel deserializeFromFile(Path filePath) throws IOException, NotSupportedVariabilityTypeException {
		for (Format format : this.supportedFormats()) {
			if (filePath.toString().endsWith(format.extension()) && format.isText()) {
				String content = Files.readString(filePath);
				var kmod = deserialize(content, format);
				kmod.setSourceFile(filePath.toString());
				return kmod;
			}
		}
		throw new NotSupportedVariabilityTypeException("No supported text format found that matches the given file's extension.");
	}

	@Override
	public Iterable<Format> supportedFormats() {
		return List.of(KconfigFormat.getInstance());
	}
}
