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
package org.eclipse.emf.cdo.tests.util;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Provides structural JSON parsing helpers for REST tests.
 *
 * @author Eike Stepper
 */
public final class RestJSONTestUtil
{
  private RestJSONTestUtil()
  {
  }

  public static Map<String, Object> readDocument(String json) throws IOException
  {
    try (JsonParser parser = new JsonFactory().createParser(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))))
    {
      Object value = readValue(parser, parser.nextToken());
      if (!(value instanceof Map<?, ?>) || parser.nextToken() != null)
      {
        throw new IOException("Expected one JSON object."); //$NON-NLS-1$
      }

      @SuppressWarnings("unchecked")
      Map<String, Object> document = (Map<String, Object>)value;
      return document;
    }
  }

  public static boolean containsField(Object value, String fieldName)
  {
    if (value instanceof Map<?, ?> map)
    {
      if (map.containsKey(fieldName))
      {
        return true;
      }

      for (Object child : map.values())
      {
        if (containsField(child, fieldName))
        {
          return true;
        }
      }
    }
    else if (value instanceof List<?> list)
    {
      for (Object child : list)
      {
        if (containsField(child, fieldName))
        {
          return true;
        }
      }
    }

    return false;
  }

  public static boolean containsValue(Object value, String expected)
  {
    if (expected.equals(value))
    {
      return true;
    }

    if (value instanceof Map<?, ?> map)
    {
      for (Object child : map.values())
      {
        if (containsValue(child, expected))
        {
          return true;
        }
      }
    }
    else if (value instanceof List<?> list)
    {
      for (Object child : list)
      {
        if (containsValue(child, expected))
        {
          return true;
        }
      }
    }

    return false;
  }

  private static Object readValue(JsonParser parser, JsonToken token) throws IOException
  {
    if (token == JsonToken.START_OBJECT)
    {
      Map<String, Object> object = new LinkedHashMap<>();

      while (parser.nextToken() != JsonToken.END_OBJECT)
      {
        object.put(parser.currentName(), readValue(parser, parser.nextToken()));
      }

      return object;
    }

    if (token == JsonToken.START_ARRAY)
    {
      List<Object> array = new ArrayList<>();

      while (parser.nextToken() != JsonToken.END_ARRAY)
      {
        array.add(readValue(parser, parser.currentToken()));
      }

      return array;
    }

    if (token == JsonToken.VALUE_STRING)
    {
      return parser.getText();
    }

    if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT)
    {
      return parser.getNumberValue();
    }

    if (token == JsonToken.VALUE_TRUE)
    {
      return Boolean.TRUE;
    }

    if (token == JsonToken.VALUE_FALSE)
    {
      return Boolean.FALSE;
    }

    if (token == JsonToken.VALUE_NULL)
    {
      return null;
    }

    throw new IOException("Unsupported JSON token: " + token); //$NON-NLS-1$
  }
}
