/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.server.internal.rest;

import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDExternal;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.common.lob.CDOClob;
import org.eclipse.emf.cdo.common.lob.CDOLob;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;

import org.eclipse.net4j.util.HexUtil;

import org.eclipse.emf.common.util.Enumerator;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EEnumLiteral;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared JSON streaming helpers for the REST endpoints.
 *
 * @author Eike Stepper
 */
public final class JsonUtil
{
  private static final JsonFactory JSON_FACTORY = createFactory();

  private JsonUtil()
  {
  }

  /**
   * Creates a generator that leaves ownership of the response stream with its transport adapter.
   *
   * @param output the response stream
   * @return a generator configured for REST streaming
   * @throws IOException if the generator cannot be created
   */
  public static JsonGenerator createGenerator(OutputStream output) throws IOException
  {
    return JSON_FACTORY.createGenerator(output);
  }

  /**
   * Creates a parser configured not to close its request stream.
   *
   * @param input the request stream
   * @return the parser
   * @throws IOException if the parser cannot be created
   */
  public static JsonParser createParser(InputStream input) throws IOException
  {
    return JSON_FACTORY.createParser(input);
  }

  /**
   * Creates a parser that enforces the configured request nesting and scalar-size limits.
   *
   * @param input the request stream
   * @param maxNestingDepth the maximum JSON nesting depth, or {@code -1} for unlimited
   * @param maxValueLength the maximum JSON string and number length, or {@code -1} for unlimited
   * @return the constrained parser
   * @throws IOException if the parser cannot be created
   */
  public static JsonParser createParser(InputStream input, int maxNestingDepth, int maxValueLength) throws IOException
  {
    int nestingDepth = maxNestingDepth == -1 ? Integer.MAX_VALUE : maxNestingDepth;
    int valueLength = maxValueLength == -1 ? Integer.MAX_VALUE : maxValueLength;

    StreamReadConstraints constraints = StreamReadConstraints.builder().maxNestingDepth(nestingDepth).maxStringLength(valueLength).maxNumberLength(valueLength)
        .build();

    JsonParser parser = JsonFactory.builder().streamReadConstraints(constraints).build().createParser(input);
    parser.disable(JsonParser.Feature.AUTO_CLOSE_SOURCE);
    return parser;
  }

  /**
   * Serializes a native CDO object ID using the canonical REST identifier format.
   *
   * @param id the persistent object ID
   * @return the REST string representation of the ID
   */
  public static String idString(CDOID id)
  {
    if (id == null || CDOIDUtil.isNull(id))
    {
      return null;
    }

    StringBuilder builder = new StringBuilder();
    CDOIDUtil.write(builder, id);
    return builder.toString();
  }

  /**
   * Flushes and closes a JSON generator while leaving its target stream open.
   *
   * @param json the generator to finish
   * @throws IOException if flushing or closing fails
   */
  public static void finish(JsonGenerator json) throws IOException
  {
    try
    {
      json.flush();
    }
    finally
    {
      json.close();
    }
  }

  /**
   * Writes one feature value and adds the source revision metadata required to reuse a referenced LOB.
   *
   * @param json the destination JSON generator
   * @param feature the feature whose value is being written
   * @param value the native feature value
   * @param source the revision that owns the feature value
   * @param index the list index, or a negative value for a single-valued feature
   * @throws IOException if JSON serialization fails
   */
  public static void writeFeatureValue(JsonGenerator json, EStructuralFeature feature, Object value, InternalCDORevision source, int index) throws IOException
  {
    writeJSONValue(json, featureValue(feature, value, source, index));
  }

  /**
   * Converts a native feature value to its JSON representation.
   *
   * @param feature the feature declaring the value
   * @param value the native feature value
   * @return the corresponding JSON value
   */
  public static Object featureValue(EStructuralFeature feature, Object value)
  {
    if (feature instanceof EReference)
    {
      if (value == null || value == CDORevisionData.NIL || value instanceof CDOID && CDOIDUtil.isNull((CDOID)value))
      {
        return null;
      }

      if (!(value instanceof CDOID))
      {
        throw new CDORestException(500, "invalid-revision-value", "A repository reference did not contain a CDO Object ID."); //$NON-NLS-1$
      }

      Map<String, Object> reference = new LinkedHashMap<>();

      CDOID id = (CDOID)value;
      if (id instanceof CDOIDExternal)
      {
        reference.put("$uri", ((CDOIDExternal)id).getURI()); //$NON-NLS-1$
      }
      else
      {
        reference.put("$ref", idString(id)); //$NON-NLS-1$
      }

      return reference;
    }

    EAttribute attribute = (EAttribute)feature;

    if (value == CDORevisionData.NIL || value == null)
    {
      return null;
    }
    else if (value instanceof CDOBlob)
    {
      return lobReference("blob", (CDOBlob)value); //$NON-NLS-1$
    }
    else if (value instanceof CDOClob)
    {
      return lobReference("clob", (CDOClob)value); //$NON-NLS-1$
    }
    else if (attribute.getEAttributeType() instanceof EEnum && value instanceof Integer)
    {
      EEnumLiteral literal = ((EEnum)attribute.getEAttributeType()).getEEnumLiteral(((Integer)value).intValue());
      return literal == null ? value.toString() : literal.getLiteral();
    }
    else if (value instanceof Boolean)
    {
      return value;
    }
    else if (value instanceof Byte || value instanceof Short || value instanceof Integer)
    {
      return Integer.valueOf(((Number)value).intValue());
    }
    else if (value instanceof Long || value instanceof BigInteger || value instanceof BigDecimal)
    {
      return value.toString();
    }
    else if (value instanceof Float || value instanceof Double)
    {
      double number = ((Number)value).doubleValue();
      if (Double.isFinite(number))
      {
        return Double.valueOf(number);
      }

      return value.toString();
    }
    else if (value instanceof Enumerator)
    {
      return ((Enumerator)value).getLiteral();
    }
    else
    {
      try
      {
        return EcoreUtil.convertToString(attribute.getEAttributeType(), value);
      }
      catch (RuntimeException ex)
      {
        throw new CDORestException(422, "unsupported-data-type", "An attribute value cannot be converted to its declared EMF data type."); //$NON-NLS-1$
      }
    }
  }

  /**
   * Converts a feature value to JSON and adds ownership metadata to referenced LOBs.
   *
   * @param feature the feature declaring the value
   * @param value the native feature value
   * @param source the revision that owns the feature value
   * @param index the list index, or a negative value for a single-valued feature
   * @return the corresponding JSON value
   */
  public static Object featureValue(EStructuralFeature feature, Object value, InternalCDORevision source, int index)
  {
    Object result = featureValue(feature, value);
    if (!(value instanceof CDOBlob) && !(value instanceof CDOClob) || !(result instanceof Map<?, ?>))
    {
      return result;
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> reference = (Map<String, Object>)result;

    @SuppressWarnings("unchecked")
    Map<String, Object> lobData = (Map<String, Object>)reference.get("$lob"); //$NON-NLS-1$

    Map<String, Object> sourceData = new LinkedHashMap<>();
    sourceData.put("object", idString(source.getID())); //$NON-NLS-1$
    sourceData.put("branch", source.getBranch().getPathName()); //$NON-NLS-1$
    sourceData.put("version", Integer.valueOf(source.getVersion())); //$NON-NLS-1$
    sourceData.put("feature", feature.getName()); //$NON-NLS-1$

    if (index >= 0)
    {
      sourceData.put("index", Integer.valueOf(index)); //$NON-NLS-1$
    }

    lobData.put("source", sourceData); //$NON-NLS-1$
    return result;
  }

  /**
   * Writes a value represented by JSON-compatible scalar, map, and list values.
   *
   * @param json the destination JSON generator
   * @param value the value to write
   * @throws IOException if JSON serialization fails
   */
  public static void writeJSONValue(JsonGenerator json, Object value) throws IOException
  {
    if (value == null)
    {
      json.writeNull();
    }
    else if (value instanceof String)
    {
      json.writeString((String)value);
    }
    else if (value instanceof Boolean)
    {
      json.writeBoolean(((Boolean)value).booleanValue());
    }
    else if (value instanceof Integer)
    {
      json.writeNumber(((Integer)value).intValue());
    }
    else if (value instanceof Long)
    {
      json.writeNumber(((Long)value).longValue());
    }
    else if (value instanceof Double)
    {
      json.writeNumber(((Double)value).doubleValue());
    }
    else if (value instanceof BigInteger)
    {
      json.writeNumber((BigInteger)value);
    }
    else if (value instanceof BigDecimal)
    {
      json.writeNumber((BigDecimal)value);
    }
    else if (value instanceof Map<?, ?>)
    {
      json.writeStartObject();

      for (Map.Entry<?, ?> entry : ((Map<?, ?>)value).entrySet())
      {
        json.writeFieldName(String.valueOf(entry.getKey()));
        writeJSONValue(json, entry.getValue());
      }

      json.writeEndObject();
    }
    else if (value instanceof List<?>)
    {
      json.writeStartArray();

      for (Object element : (List<?>)value)
      {
        writeJSONValue(json, element);
      }

      json.writeEndArray();
    }
    else
    {
      throw new IllegalArgumentException("Unsupported JSON value: " + value.getClass().getName()); //$NON-NLS-1$
    }
  }

  /**
   * Returns the JSON reference representation of a native LOB.
   *
   * @param lob the native LOB
   * @return the LOB reference value
   */
  public static Object lobValue(CDOLob<?> lob)
  {
    return lobReference(lob instanceof CDOBlob ? "blob" : "clob", lob); //$NON-NLS-1$ //$NON-NLS-2$
  }

  private static Map<String, Object> lobReference(String kind, CDOLob<?> lob)
  {
    Map<String, Object> lobData = new LinkedHashMap<>();
    lobData.put("kind", kind); //$NON-NLS-1$
    lobData.put("id", HexUtil.bytesToHex(lob.getID())); //$NON-NLS-1$
    lobData.put("size", Long.valueOf(lob.getSize())); //$NON-NLS-1$

    Map<String, Object> reference = new LinkedHashMap<>();
    reference.put("$lob", lobData); //$NON-NLS-1$
    return reference;
  }

  private static JsonFactory createFactory()
  {
    JsonFactory factory = new JsonFactory();
    factory.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
    factory.disable(JsonParser.Feature.AUTO_CLOSE_SOURCE);
    return factory;
  }
}
