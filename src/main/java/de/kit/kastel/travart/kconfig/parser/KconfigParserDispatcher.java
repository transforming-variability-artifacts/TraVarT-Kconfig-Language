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
package de.kit.kastel.travart.kconfig.parser;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.antlr.runtime.ANTLRStringStream;
import org.antlr.runtime.CharStream;
import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.RecognitionException;
import org.antlr.runtime.tree.CommonTree;

/**
 * Invoke ANTLR-generated parser on a Kconfig file.
 */
public class KconfigParserDispatcher {

	public CommonTree parse(File toParse) throws IOException {
		CharStream cs = new ANTLRStringStream(KconfigPreprocessor.prepare(Files.readString(toParse.toPath())));
		LKCLexer lexer = new LKCLexer(cs);
		return parse(lexer);
	}

	public CommonTree parse(String parsed) throws IOException {
		ANTLRStringStream antlrStream = new ANTLRStringStream(KconfigPreprocessor.prepare(parsed));
		LKCLexer lexer = new LKCLexer(antlrStream);
		return parse(lexer);
	}

	/**
	 * Without the check, ANTLR skips invalid parts of the file and the resulting
	 * model would silently differ from the file.
	 */
	private CommonTree parse(LKCLexer lexer) throws IOException {
		LKCParser parser = new LKCParser(new CommonTokenStream(lexer));
		CommonTree tree;
		try {
			tree = parser.input().getTree();
		} catch (RecognitionException e) {
			throw new IOException(e);
		}
		List<String> errors = new ArrayList<>(lexer.getErrors());
		errors.addAll(parser.getErrors());
		if (!errors.isEmpty()) {
			throw new IOException("Invalid Kconfig: " + String.join("; ", errors));
		}
		return tree;
	}
}
