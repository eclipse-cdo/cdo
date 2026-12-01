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
package org.eclipse.emf.cdo.server.rest.servlet.jakarta;

import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Jakarta Servlet adapter for the transport-neutral CDO REST service. A servlet container owns this servlet's
 * lifecycle, threads, connectors, authentication filters, and HTTP server. Register it at any customer-selected mapping
 * such as {@code /cdo/*}; the service receives the path relative to that mapping and the supplied HTTP headers. The
 * service can use a configured transport-neutral authenticator, and the container's standard principal is available to
 * authenticators that trust servlet authentication.
 *
 * @author Eike Stepper
 */
public final class CDORestServlet extends HttpServlet
{
  /**
   * Servlet context attribute used by the no-argument constructor to find the programmatically configured service.
   */
  public static final String SERVICE_ATTRIBUTE = CDORestServlet.class.getName() + ".service";

  private static final long serialVersionUID = 1L;

  private CDORestService service;

  /**
   * Creates a servlet for registration through a standard servlet container. Before servlet initialization, the
   * surrounding application must place a {@link CDORestService} in the servlet context under
   * {@link #SERVICE_ATTRIBUTE}.
   */
  public CDORestServlet()
  {
  }

  /**
   * Creates a servlet bound to a service instance, suitable for programmatic registration in an existing HTTP server.
   * The service instance remains owned by the caller and can be shared with other adapters.
   *
   * @param service the transport-neutral service to receive requests
   */
  public CDORestServlet(CDORestService service)
  {
    this.service = Objects.requireNonNull(service, "service");
  }

  /**
   * Returns the service bound at initialization, primarily for containers that inspect servlet instances after
   * registration.
   *
   * @return the shared transport-neutral service
   */
  public CDORestService getRestService()
  {
    return service;
  }

  @Override
  public void init() throws ServletException
  {
    if (service == null)
    {
      Object configured = getServletContext().getAttribute(SERVICE_ATTRIBUTE);
      if (!(configured instanceof CDORestService))
      {
        throw new ServletException("Servlet context attribute '" + SERVICE_ATTRIBUTE + "' must contain a CDORestService");
      }

      service = (CDORestService)configured;
    }
  }

  @Override
  protected void service(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException
  {
    String method = request.getMethod();
    String path = rawPathInfo(request);
    String query = request.getQueryString();
    String contentType = request.getContentType();
    ServletInputStream inputStream = request.getInputStream();

    Map<String, List<String>> headers = new LinkedHashMap<>();
    Enumeration<String> names = request.getHeaderNames();

    while (names != null && names.hasMoreElements())
    {
      String name = names.nextElement();
      List<String> values = new ArrayList<>();
      Enumeration<String> headerValues = request.getHeaders(name);

      while (headerValues != null && headerValues.hasMoreElements())
      {
        values.add(headerValues.nextElement());
      }

      headers.put(name, values);
    }

    service.service(new CDORestRequest(method, path, query, contentType, inputStream, headers, request.getUserPrincipal()), new ServletResponse(response));
  }

  private static String rawPathInfo(HttpServletRequest request) throws ServletException
  {
    String requestURI = normalizePercentEncoding(request.getRequestURI());
    String mappingPrefix = encodePath(request.getContextPath()) + encodePath(request.getServletPath());
    if (!requestURI.startsWith(mappingPrefix))
    {
      throw new ServletException("The request URI does not match the servlet mapping");
    }

    String path = requestURI.substring(mappingPrefix.length());
    return path.isEmpty() ? "/" : path;
  }

  private static String encodePath(String path) throws ServletException
  {
    try
    {
      return new URI(null, null, path, null).getRawPath();
    }
    catch (URISyntaxException ex)
    {
      throw new ServletException("The servlet mapping contains an invalid path", ex);
    }
  }

  private static String normalizePercentEncoding(String path)
  {
    StringBuilder normalized = new StringBuilder(path.length());

    for (int i = 0; i < path.length(); i++)
    {
      char c = path.charAt(i);
      if (c == '%' && i + 2 < path.length() && isHex(path.charAt(i + 1)) && isHex(path.charAt(i + 2)))
      {
        normalized.append('%');
        normalized.append(Character.toUpperCase(path.charAt(++i)));
        normalized.append(Character.toUpperCase(path.charAt(++i)));
      }
      else
      {
        normalized.append(c);
      }
    }

    return normalized.toString();
  }

  private static boolean isHex(char c)
  {
    return c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
  }

  /**
   * Adapts the Jakarta Servlet response without transferring ownership of its output stream.
   *
   * @author Eike Stepper
   */
  private static final class ServletResponse implements CDORestResponse
  {
    private final HttpServletResponse response;

    private OutputStream output;

    public ServletResponse(HttpServletResponse response)
    {
      this.response = response;
    }

    @Override
    public void setStatus(int status)
    {
      response.setStatus(status);
    }

    @Override
    public void setHeader(String name, String value)
    {
      response.setHeader(name, value);
    }

    @Override
    public OutputStream getOutputStream() throws IOException
    {
      if (output == null)
      {
        output = response.getOutputStream();
      }

      return output;
    }

    @Override
    public boolean isCommitted()
    {
      return response.isCommitted();
    }
  }
}
