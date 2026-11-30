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
package org.eclipse.emf.cdo.server.rest.jetty;

import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;

import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Handles CDO REST requests inside a Jetty Core handler tree. Mount an instance below a {@code ContextHandler} to
 * choose its external path; the context path is removed before the request is passed to the transport-neutral service.
 * The handler does not own the surrounding Jetty server or its lifecycle.
 *
 * <p>Jetty invokes this handler as blocking because revision access and JSON processing are synchronous. Response bytes
 * are written through Jetty's blocking content sink in bounded chunks, and the request callback is completed only after
 * the final response write succeeds.
 *
 * @author Eike Stepper
 */
public final class CDORestJettyHandler extends Handler.Abstract
{
  private final CDORestService service;

  /**
   * Creates a handler that delegates all REST processing to the supplied service.
   *
   * @param service the shared transport-neutral REST service
   */
  public CDORestJettyHandler(CDORestService service)
  {
    super(InvocationType.BLOCKING);
    this.service = Objects.requireNonNull(service, "service");
  }

  @Override
  public boolean handle(Request request, Response response, Callback callback)
  {
    JettyResponse restResponse = new JettyResponse(response);

    String path = request.getHttpURI().getPath();
    String contextPath = Request.getContextPath(request);
    if (contextPath != null && !contextPath.isEmpty() && path != null)
    {
      if (path.equals(contextPath))
      {
        path = "/"; //$NON-NLS-1$
      }
      else if (path.startsWith(contextPath + "/")) //$NON-NLS-1$
      {
        path = path.substring(contextPath.length());
      }
    }

    if (path == null || path.isEmpty())
    {
      path = "/"; //$NON-NLS-1$
    }

    try
    {

      try (InputStream input = Request.asInputStream(request))
      {
        String method = request.getMethod();
        String query = request.getHttpURI().getQuery();
        String contentType = request.getHeaders().get(HttpHeader.CONTENT_TYPE);
        Map<String, List<String>> headers = new LinkedHashMap<>();

        for (HttpField header : request.getHeaders())
        {
          headers.computeIfAbsent(header.getName(), key -> new ArrayList<>()).add(header.getValue());
        }

        service.service(new CDORestRequest(method, path, query, contentType, input, headers), restResponse);
        restResponse.finish();
      }
    }
    catch (Exception ex)
    {
      restResponse.abort();

      if (response.isCommitted())
      {
        callback.failed(ex);
      }
      else
      {
        restResponse.writeProblem(callback);
      }

      return true;
    }

    callback.succeeded();
    return true;
  }

  /**
   * Maps the Jetty response to the REST response contract without taking ownership of the response itself.
   *
   * @author Eike Stepper
   */
  private static final class JettyResponse implements CDORestResponse
  {
    private static final byte[] INTERNAL_ERROR = ("{\"type\":\"about:blank\",\"title\":\"Internal Server Error\","
        + "\"status\":500,\"detail\":\"The REST request could not be completed.\",\"code\":\"internal-error\"}").getBytes(StandardCharsets.UTF_8);

    private final Response response;

    private JettyOutputStream output;

    public JettyResponse(Response response)
    {
      this.response = response;
    }

    @Override
    public OutputStream getOutputStream()
    {
      if (output == null)
      {
        output = new JettyOutputStream(response);
      }

      return output;
    }

    @Override
    public boolean isCommitted()
    {
      return response.isCommitted();
    }

    @Override
    public void setStatus(int status)
    {
      response.setStatus(status);
    }

    @Override
    public void setHeader(String name, String value)
    {
      response.getHeaders().put(name, value);
    }

    private void finish() throws IOException
    {
      if (output == null)
      {
        Content.Sink.write(response, true, ByteBuffer.allocate(0));
      }
      else
      {
        output.close();
      }
    }

    private void abort()
    {
      if (output != null)
      {
        output.abort();
      }
    }

    private void writeProblem(Callback callback)
    {
      response.setStatus(500);
      response.getHeaders().put(HttpHeader.CONTENT_TYPE, "application/problem+json; charset=utf-8");

      try
      {
        Content.Sink.write(response, true, ByteBuffer.wrap(INTERNAL_ERROR));
        callback.succeeded();
      }
      catch (IOException ex)
      {
        callback.failed(ex);
      }
    }
  }

  /**
   * Streams JSON to the blocking Jetty sink in bounded chunks. The final write provides Jetty with an explicit
   * end-of-content signal.
   *
   * @author Eike Stepper
   */
  private static final class JettyOutputStream extends OutputStream
  {
    private static final int BUFFER_SIZE = 8192;

    private final byte[] buffer = new byte[BUFFER_SIZE];

    private final Content.Sink sink;

    private int count;

    private boolean closed;

    public JettyOutputStream(Content.Sink sink)
    {
      this.sink = sink;
    }

    @Override
    public void write(int value) throws IOException
    {
      ensureOpen();

      if (count == buffer.length)
      {
        flushBuffer(false);
      }

      buffer[count++] = (byte)value;
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException
    {
      Objects.checkFromIndexSize(offset, length, bytes.length);
      ensureOpen();

      while (length > 0)
      {
        int copied = Math.min(buffer.length - count, length);
        System.arraycopy(bytes, offset, buffer, count, copied);
        count += copied;
        offset += copied;
        length -= copied;

        if (count == buffer.length)
        {
          flushBuffer(false);
        }
      }
    }

    @Override
    public void flush() throws IOException
    {
      ensureOpen();

      if (count > 0)
      {
        flushBuffer(false);
      }
    }

    @Override
    public void close() throws IOException
    {
      if (!closed)
      {
        closed = true;
        flushBuffer(true);
      }
    }

    private void abort()
    {
      closed = true;
      count = 0;
    }

    private void flushBuffer(boolean last) throws IOException
    {
      ByteBuffer bytes = ByteBuffer.wrap(buffer, 0, count);
      Content.Sink.write(sink, last, bytes);
      count = 0;
    }

    private void ensureOpen() throws IOException
    {
      if (closed)
      {
        throw new IOException("The Jetty response stream is closed");
      }
    }
  }
}
