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
package org.eclipse.emf.cdo.server.rest;

import java.io.InputStream;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Describes one HTTP request at the transport-neutral REST service boundary. The path is the raw encoded path relative
 * to the adapter's configured mount point; the query string remains in its encoded HTTP form so that the service can
 * reject malformed escapes consistently. Request headers are copied into an immutable, case-insensitive map so
 * transport-neutral extensions can inspect the original HTTP request metadata.
 *
 * @author Eike Stepper
 */
public final class CDORestRequest
{
  private final String method;

  private final String path;

  private final String queryString;

  private final String contentType;

  private final InputStream body;

  private final Map<String, List<String>> headers;

  private final Principal principal;

  /**
   * Creates a request description for a single service invocation.
   *
   * @param method the HTTP method, such as {@code GET} or {@code POST}; it is normalized to upper case
   * @param path the raw encoded path relative to the service mount, beginning with a slash
   * @param queryString the raw query string, or {@code null} when no query was supplied
   * @param contentType the request media type, or {@code null} when the request has no body
   * @param body the body stream, or {@code null} when the request has no body
   */
  public CDORestRequest(String method, String path, String queryString, String contentType, InputStream body)
  {
    this(method, path, queryString, contentType, body, Collections.emptyMap(), null);
  }

  /**
   * Creates a request description including its HTTP headers.
   * <p>
   * Header names are matched without regard to case, and both the map and its value lists are copied and made
   * immutable. Header values are retained in their supplied order. Header metadata is untrusted unless an authenticator
   * validates it.
   *
   * @param method the HTTP method, such as {@code GET} or {@code POST}; it is normalized to upper case
   * @param path the raw encoded path relative to the service mount, beginning with a slash
   * @param queryString the raw query string, or {@code null} when no query was supplied
   * @param contentType the request media type, or {@code null} when the request has no body
   * @param body the body stream, or {@code null} when the request has no body
   * @param headers the HTTP header names and values supplied by the transport
   * @throws NullPointerException if a required request field, header name, or header value list is {@code null}
   */
  public CDORestRequest(String method, String path, String queryString, String contentType, InputStream body, Map<String, ? extends List<String>> headers)
  {
    this(method, path, queryString, contentType, body, headers, null);
  }

  /**
   * Creates a request description including headers and a principal asserted by a trusted transport integration.
   * <p>
   * The principal must come from a transport's standard authenticated-principal mechanism, such as a Jakarta Servlet
   * container. A header that merely names a user must never be supplied as this value.
   *
   * @param method the HTTP method, such as {@code GET} or {@code POST}; it is normalized to upper case
   * @param path the raw encoded path relative to the service mount, beginning with a slash
   * @param queryString the raw query string, or {@code null} when no query was supplied
   * @param contentType the request media type, or {@code null} when the request has no body
   * @param body the body stream, or {@code null} when the request has no body
   * @param headers the HTTP header names and values supplied by the transport
   * @param principal an optional principal supplied by a trusted transport, or {@code null}
   * @throws NullPointerException if a required request field, header name, or header value list is {@code null}
   */
  public CDORestRequest(String method, String path, String queryString, String contentType, InputStream body, Map<String, ? extends List<String>> headers,
      Principal principal)
  {
    this.method = Objects.requireNonNull(method, "method").toUpperCase(Locale.ROOT);
    this.path = Objects.requireNonNull(path, "path");
    this.queryString = queryString;
    this.contentType = contentType;
    this.body = body;
    this.headers = copyHeaders(headers);
    this.principal = principal;
  }

  /**
   * Returns the normalized HTTP method used for route selection.
   *
   * @return the upper-case HTTP method
   */
  public String getMethod()
  {
    return method;
  }

  /**
   * Returns the raw encoded path relative to the configured mount point.
   *
   * @return a path beginning with a slash
   */
  public String getPath()
  {
    return path;
  }

  /**
   * Returns the raw encoded query string so the REST service can apply consistent validation and decoding.
   *
   * @return the query string, or {@code null} when absent
   */
  public String getQueryString()
  {
    return queryString;
  }

  /**
   * Returns the media type supplied by the caller.
   *
   * @return the content type, or {@code null} when absent
   */
  public String getContentType()
  {
    return contentType;
  }

  /**
   * Returns an immutable copy of all supplied HTTP headers. The returned map uses case-insensitive header-name lookup.
   *
   * @return an immutable map from header names to their ordered values
   */
  public Map<String, List<String>> getHeaders()
  {
    return headers;
  }

  /**
   * Returns the optional principal supplied by a trusted transport integration.
   *
   * @return the trusted principal, or {@code null} when the transport has not asserted one
   */
  public Principal getPrincipal()
  {
    return principal;
  }

  /**
   * Returns the values of one supplied HTTP header, matching its name without regard to case.
   *
   * @param name the header name to find
   * @return the ordered header values, or an empty list if the header was not supplied
   * @throws NullPointerException if {@code name} is {@code null}
   */
  public List<String> getHeaderValues(String name)
  {
    List<String> values = headers.get(Objects.requireNonNull(name, "name")); //$NON-NLS-1$
    return values == null ? Collections.emptyList() : values;
  }

  /**
   * Returns the caller-owned request body stream. The service reads at most its configured request-size limit and does
   * not close the stream.
   *
   * @return the request body, or {@code null} when absent
   */
  public InputStream getBody()
  {
    return body;
  }

  private static Map<String, List<String>> copyHeaders(Map<String, ? extends List<String>> source)
  {
    Objects.requireNonNull(source, "headers"); //$NON-NLS-1$
    Map<String, List<String>> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    for (Map.Entry<String, ? extends List<String>> entry : source.entrySet())
    {
      String name = Objects.requireNonNull(entry.getKey(), "header name"); //$NON-NLS-1$
      List<String> suppliedValues = Objects.requireNonNull(entry.getValue(), "header values"); //$NON-NLS-1$
      List<String> copiedValues = result.computeIfAbsent(name, key -> new ArrayList<>());

      for (String value : suppliedValues)
      {
        copiedValues.add(Objects.requireNonNull(value, "header value")); //$NON-NLS-1$
      }
    }

    for (Map.Entry<String, List<String>> entry : result.entrySet())
    {
      entry.setValue(Collections.unmodifiableList(entry.getValue()));
    }

    return Collections.unmodifiableMap(result);
  }
}
