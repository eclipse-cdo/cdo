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

import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDExternal;
import org.eclipse.emf.cdo.common.id.CDOIDReference;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.model.CDOClassifierRef;
import org.eclipse.emf.cdo.common.protocol.CDOProtocolConstants;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.util.CDOCommonUtil;
import org.eclipse.emf.cdo.common.util.CDOQueryInfo;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalQueryManager;
import org.eclipse.emf.cdo.spi.server.InternalQueryResult;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalView;

import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Builds and executes the three built-in CDO query languages for the REST surface.
 *
 * @author Eike Stepper
 */
public final class QueryService
{
  private static final Set<String> RESOURCE_QUERY_FIELDS = Set.of("name", "folder", "exactMatch"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

  private static final Set<String> INSTANCE_QUERY_FIELDS = Set.of("namespaceURI", "classifier", "exact"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

  private static final Set<String> XREF_QUERY_FIELDS = Set.of("targets", "sourceReferences"); //$NON-NLS-1$ //$NON-NLS-2$

  private QueryService()
  {
  }

  /**
   * Executes a bounded query and writes the authorized result graph.
   *
   * @param request the REST request containing the query body
   * @param response the response receiving the query result
   * @param context the authenticated repository request context
   * @param language the requested CDO query language
   * @param options the graph projection options
   * @param includeGraph whether to include object graphs for returned objects
   * @throws IOException if the request or response stream cannot be read or written
   */
  public static void execute(CDORestRequest request, CDORestResponse response, RepositoryRequestContext context, String language, GraphOptions options,
      boolean includeGraph) throws IOException
  {
    Map<String, Object> body = readBody(request.getBody(), context.getConfiguration().getMaxRequestBytes(), context.getConfiguration().getMaxJsonDepth());

    Query query = createQuery(body, context, language);
    int configuredCandidates = context.getConfiguration().getMaxQueryCandidates();
    int candidateLimit = configuredCandidates == CDORestConfiguration.UNLIMITED || configuredCandidates == Integer.MAX_VALUE ? Integer.MAX_VALUE - 1
        : configuredCandidates;
    CDOQueryInfo info = CDOCommonUtil.createCDOQueryInfo(language, query.queryString, null, candidateLimit + 1, query.parameters);

    InternalView view = context.openQueryView();
    InternalQueryManager manager = context.getRepository().getQueryManager();
    InternalQueryResult result = null;
    boolean completed = false;
    boolean cancelled = false;
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(context.getConfiguration().getQueryTimeoutMillis());
    List<Object> authorized = new ArrayList<>();
    boolean truncated = false;
    int candidatesRead = 0;
    int resultLimit = context.getConfiguration().getMaxQueryResults();

    try
    {
      result = manager.execute(view, info);

      while (true)
      {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0)
        {
          throw new CDORestException(504, "query-timeout", "The native query exceeded the configured execution time."); //$NON-NLS-1$
        }

        Object value;

        try
        {
          value = result.getQueue().poll(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS);
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new CDORestException(503, "query-interrupted", "The native query was interrupted."); //$NON-NLS-1$
        }
        catch (RuntimeException ex)
        {
          throw new CDORestException(500, "native-query-failed", "The native repository query failed."); //$NON-NLS-1$
        }

        if (value == null)
        {
          if (result.getQueue().isClosed())
          {
            break;
          }

          continue;
        }

        if (++candidatesRead > candidateLimit)
        {
          truncated = true;
          cancel(manager, result);
          cancelled = true;
          break;
        }

        if (value instanceof Throwable)
        {
          throw new CDORestException(500, "native-query-failed", "The native repository query failed."); //$NON-NLS-1$
        }

        Object resultValue = value instanceof CDORevision ? ((CDORevision)value).getID() : value;
        if (isReadable(resultValue, context))
        {
          if (resultLimit != CDORestConfiguration.UNLIMITED && authorized.size() >= resultLimit)
          {
            truncated = true;
            cancel(manager, result);
            cancelled = true;
            break;
          }

          authorized.add(resultValue);
        }
      }

      completed = true;
      response.setStatus(200);
      response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
      GraphReaderService graphReader = includeGraph ? new GraphReaderService(context, options) : null;
      List<CDOID> graphRoots = new ArrayList<>();

      if (includeGraph)
      {
        for (Object value : authorized)
        {
          graphRoots.add(value instanceof CDOIDReference ? ((CDOIDReference)value).getSourceObject() : (CDOID)value);
        }
      }

      writeResponse(response.getOutputStream(), language, context.getBranchPoint(), authorized, truncated, candidateLimit, resultLimit, graphReader,
          graphRoots);
    }
    finally
    {
      try
      {
        if (result != null && !completed && !cancelled)
        {
          cancel(manager, result);
        }
      }
      finally
      {
        try
        {
          if (result != null)
          {
            result.close();
          }
        }
        finally
        {
          LifecycleUtil.deactivate(view);
        }
      }
    }
  }

  private static void cancel(InternalQueryManager manager, InternalQueryResult result)
  {
    if (manager.isRunning(result.getQueryID()))
    {
      try
      {
        manager.cancel(result.getQueryID());
      }
      catch (RuntimeException ex)
      {
        if (manager.isRunning(result.getQueryID()))
        {
          throw new CDORestException(500, "query-cancellation-failed", "The native repository query could not be cancelled."); //$NON-NLS-1$
        }
      }
    }
  }

  private static Query createQuery(Map<String, Object> body, RepositoryRequestContext context, String language)
  {
    InternalRepository repository = context.getRepository();
    Set<String> allowedFields;

    if (CDOProtocolConstants.QUERY_LANGUAGE_RESOURCES.equals(language))
    {
      allowedFields = RESOURCE_QUERY_FIELDS;
    }
    else if (CDOProtocolConstants.QUERY_LANGUAGE_INSTANCES.equals(language))
    {
      allowedFields = INSTANCE_QUERY_FIELDS;
    }
    else if (CDOProtocolConstants.QUERY_LANGUAGE_XREFS.equals(language))
    {
      allowedFields = XREF_QUERY_FIELDS;
    }
    else
    {
      throw new CDORestException(400, "unsupported-query-language", "Only the native resources, instances, and xrefs query languages are enabled."); //$NON-NLS-1$
    }

    for (String name : body.keySet())
    {
      if (!allowedFields.contains(name))
      {
        throw new CDORestException(400, "unknown-query-field", "The query body contains an unsupported field."); //$NON-NLS-1$
      }
    }

    if (CDOProtocolConstants.QUERY_LANGUAGE_RESOURCES.equals(language))
    {
      String name = string(body, "name", false);
      String folderRef = string(body, "folder", false);
      CDOID folderID = folderRef == null ? null : RestUtil.parseID(folderRef);
      Map<String, Object> parameters = new LinkedHashMap<>();
      parameters.put(CDOProtocolConstants.QUERY_LANGUAGE_RESOURCES_FOLDER_ID, folderID);
      parameters.put(CDOProtocolConstants.QUERY_LANGUAGE_RESOURCES_EXACT_MATCH, Boolean.valueOf(bool(body, "exactMatch", false)));
      return new Query(name, parameters);
    }

    if (CDOProtocolConstants.QUERY_LANGUAGE_INSTANCES.equals(language))
    {
      String nsURI = string(body, "namespaceURI", true);
      String classifierName = string(body, "classifier", true);
      EPackage ePackage = repository.getPackageRegistry().getEPackage(nsURI);
      EClass eClass = ePackage == null ? null : asEClass(ePackage.getEClassifier(classifierName));
      if (eClass == null)
      {
        throw new CDORestException(400, "invalid-classifier", "The requested classifier is not a class in the repository package registry."); //$NON-NLS-1$
      }

      Map<String, Object> parameters = new LinkedHashMap<>();
      parameters.put(CDOProtocolConstants.QUERY_LANGUAGE_INSTANCES_TYPE, eClass);
      if (bool(body, "exact", false))
      {
        parameters.put(CDOProtocolConstants.QUERY_LANGUAGE_INSTANCES_EXACT, Boolean.TRUE);
      }

      return new Query(null, parameters);
    }

    if (CDOProtocolConstants.QUERY_LANGUAGE_XREFS.equals(language))
    {
      Object rawTargets = body.get("targets");
      if (!(rawTargets instanceof List<?>) || ((List<?>)rawTargets).isEmpty())
      {
        throw new CDORestException(400, "missing-query-targets", "An xrefs query requires at least one target."); //$NON-NLS-1$
      }

      StringBuilder queryString = new StringBuilder();

      for (Object rawTarget : (List<?>)rawTargets)
      {
        Map<String, Object> target = asMap(rawTarget, "targets"); //$NON-NLS-1$

        boolean external = target.containsKey("$uri"); //$NON-NLS-1$
        if (external == target.containsKey("$ref")) //$NON-NLS-1$
        {
          throw new CDORestException(400, "invalid-query-target", "An xrefs target must contain exactly one of $ref or $uri."); //$NON-NLS-1$
        }

        String identity = string(target, external ? "$uri" : "$ref", true); //$NON-NLS-1$ //$NON-NLS-2$
        rejectDelimiter(identity);
        String classifierURI = classifierURI(target, context, external);

        if (queryString.length() != 0)
        {
          queryString.append('|');
        }

        queryString.append(external ? 'e' : 'i');
        queryString.append(external ? CDOIDUtil.createExternal(identity).toURIFragment() : RestUtil.parseID(identity).toURIFragment());
        queryString.append('|').append(classifierURI);
      }

      Map<String, Object> parameters = new LinkedHashMap<>();

      Object rawReferences = body.get("sourceReferences"); //$NON-NLS-1$
      if (rawReferences != null)
      {
        if (!(rawReferences instanceof List<?>))
        {
          throw new CDORestException(400, "invalid-source-references", "sourceReferences must be an array."); //$NON-NLS-1$
        }

        StringBuilder restrictions = new StringBuilder();

        for (Object rawReference : (List<?>)rawReferences)
        {
          Map<String, Object> reference = asMap(rawReference, "sourceReferences"); //$NON-NLS-1$
          Map<String, Object> declaredBy = asMap(reference.get("declaredBy"), "declaredBy"); //$NON-NLS-1$
          String nsURI = string(declaredBy, "package", true);
          String classifier = string(declaredBy, "name", true);
          String feature = string(reference, "name", true);
          rejectClassifierDelimiter(nsURI);
          rejectClassifierDelimiter(classifier);
          rejectClassifierDelimiter(feature);
          EPackage ePackage = repository.getPackageRegistry().getEPackage(nsURI);
          EClass type = ePackage == null ? null : asEClass(ePackage.getEClassifier(classifier));

          EReference eReference = type == null ? null : asEReference(type.getEStructuralFeature(feature));
          if (eReference == null)
          {
            throw new CDORestException(400, "invalid-source-reference", "A source reference does not identify a repository EReference."); //$NON-NLS-1$
          }

          if (restrictions.length() != 0)
          {
            restrictions.append('|');
          }

          restrictions.append(nsURI).append('#').append(classifier).append('|').append(feature);
        }

        parameters.put(CDOProtocolConstants.QUERY_LANGUAGE_XREFS_SOURCE_REFERENCES, restrictions.toString());
      }

      return new Query(queryString.toString(), parameters);
    }

    throw new CDORestException(400, "unsupported-query-language", "Only the native resources, instances, and xrefs query languages are enabled."); //$NON-NLS-1$
  }

  private static boolean isReadable(Object value, RepositoryRequestContext context)
  {
    if (value instanceof CDOIDReference)
    {
      CDOIDReference reference = (CDOIDReference)value;
      return readable(reference.getSourceObject(), context) && (reference.getTargetObject().isExternal() || readable(reference.getTargetObject(), context));
    }

    return value instanceof CDOID && readable((CDOID)value, context);
  }

  private static boolean readable(CDOID id, RepositoryRequestContext context)
  {
    InternalCDORevision revision = context.getRevision(id);
    return revision != null && context.getPermission(revision).isReadable();
  }

  private static void writeResponse(OutputStream output, String language, CDOBranchPoint branchPoint, List<Object> results, boolean truncated,
      int candidateLimit, int resultLimit, GraphReaderService graphReader, List<CDOID> graphRoots) throws IOException
  {
    JsonGenerator json = JsonUtil.createGenerator(output);
    json.writeStartObject();
    json.writeStringField("language", language); //$NON-NLS-1$
    json.writeFieldName("branchPoint"); //$NON-NLS-1$
    BranchService.writeBranchPoint(json, branchPoint);
    json.writeArrayFieldStart("results"); //$NON-NLS-1$

    for (Object value : results)
    {
      if (value instanceof CDOIDReference)
      {
        CDOIDReference reference = (CDOIDReference)value;
        json.writeStartObject();
        json.writeObjectFieldStart("target"); //$NON-NLS-1$
        writeID(json, reference.getTargetObject());
        json.writeEndObject();
        json.writeObjectFieldStart("source"); //$NON-NLS-1$
        writeID(json, reference.getSourceObject());
        json.writeEndObject();
        json.writeObjectFieldStart("sourceReference"); //$NON-NLS-1$
        json.writeObjectFieldStart("declaredBy"); //$NON-NLS-1$
        json.writeStringField("package", reference.getSourceReference().getEContainingClass().getEPackage().getNsURI()); //$NON-NLS-1$
        json.writeStringField("name", reference.getSourceReference().getEContainingClass().getName()); //$NON-NLS-1$
        json.writeEndObject();
        json.writeStringField("name", reference.getSourceReference().getName()); //$NON-NLS-1$

        if (reference.getSourceIndex() >= 0)
        {
          json.writeNumberField("index", reference.getSourceIndex()); //$NON-NLS-1$
        }

        json.writeEndObject();
        json.writeEndObject();
      }
      else
      {
        json.writeStartObject();
        writeID(json, (CDOID)value);
        json.writeEndObject();
      }
    }

    json.writeEndArray();
    json.writeBooleanField("truncated", truncated); //$NON-NLS-1$
    json.writeNumberField("candidateLimit", candidateLimit); //$NON-NLS-1$
    json.writeNumberField("resultLimit", resultLimit); //$NON-NLS-1$

    if (graphReader != null)
    {
      json.writeFieldName("graph"); //$NON-NLS-1$
      graphReader.writeQueryGraph(json, graphRoots);
    }

    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private static void writeID(JsonGenerator json, CDOID id) throws IOException
  {
    if (id.isExternal())
    {
      json.writeStringField("$uri", ((CDOIDExternal)id).getURI()); //$NON-NLS-1$
    }
    else
    {
      json.writeStringField("$ref", JsonUtil.idString(id)); //$NON-NLS-1$
    }
  }

  private static String classifierURI(Map<String, Object> target, RepositoryRequestContext context, boolean external)
  {
    String nsURI;
    String classifier;

    if (external)
    {
      nsURI = string(target, "namespaceURI", true);
      classifier = string(target, "classifier", true);
    }
    else
    {
      CDOID targetID = RestUtil.parseID(string(target, "$ref", true)); //$NON-NLS-1$

      InternalCDORevision revision = context.getRevision(targetID);
      if (revision == null || !context.getPermission(revision).isReadable())
      {
        throw new CDORestException(404, "query-target-not-found", "The internal xrefs target is not readable at the selected branch point."); //$NON-NLS-1$
      }

      nsURI = revision.getEClass().getEPackage().getNsURI();
      classifier = revision.getEClass().getName();
      String suppliedNSURI = string(target, "namespaceURI", false);
      String suppliedClassifier = string(target, "classifier", false);

      if (suppliedNSURI != null && !suppliedNSURI.equals(nsURI) || suppliedClassifier != null && !suppliedClassifier.equals(classifier))
      {
        throw new CDORestException(400, "target-type-mismatch", "An internal xrefs target classifier must match its authorized persistent revision."); //$NON-NLS-1$
      }
    }

    rejectClassifierDelimiter(nsURI);
    rejectClassifierDelimiter(classifier);

    EPackage ePackage = context.getRepository().getPackageRegistry().getEPackage(nsURI);
    if (ePackage == null || !(ePackage.getEClassifier(classifier) instanceof EClass))
    {
      throw new CDORestException(400, "invalid-target-type", "The xrefs target type is not an EClass in the repository package registry."); //$NON-NLS-1$
    }

    return new CDOClassifierRef(nsURI, classifier).getURI();
  }

  private static Map<String, Object> readBody(InputStream input, long maximum, int maxJsonDepth) throws IOException
  {
    if (input == null)
    {
      throw new CDORestException(400, "missing-query-body", "A query request requires a JSON body."); //$NON-NLS-1$
    }

    try (JsonParser parser = JsonUtil.createParser(new LimitedBodyInputStream(input, maximum), maxJsonDepth,
        maximum >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int)maximum))
    {
      if (parser.nextToken() != JsonToken.START_OBJECT)
      {
        throw new CDORestException(400, "invalid-query-body", "A query body must be a JSON object."); //$NON-NLS-1$
      }

      Map<String, Object> result = readObject(parser);

      if (parser.nextToken() != null)
      {
        throw new CDORestException(400, "invalid-query-body", "A query body must contain exactly one JSON object."); //$NON-NLS-1$
      }

      return result;
    }
  }

  private static Map<String, Object> readObject(JsonParser parser) throws IOException
  {
    Map<String, Object> object = new LinkedHashMap<>();

    while (parser.nextToken() != JsonToken.END_OBJECT)
    {
      if (parser.currentToken() != JsonToken.FIELD_NAME)
      {
        throw new CDORestException(400, "invalid-query-body", "A query body contains an invalid field."); //$NON-NLS-1$
      }

      String name = parser.currentName();
      if (object.containsKey(name))
      {
        throw new CDORestException(400, "duplicate-query-field", "A query field is specified more than once."); //$NON-NLS-1$
      }

      JsonToken token = parser.nextToken();
      if (token == JsonToken.START_OBJECT)
      {
        object.put(name, readObject(parser));
      }
      else if (token == JsonToken.START_ARRAY)
      {
        List<Object> values = new ArrayList<>();

        while (parser.nextToken() != JsonToken.END_ARRAY)
        {
          if (parser.currentToken() != JsonToken.START_OBJECT)
          {
            throw new CDORestException(400, "invalid-query-body", "Query arrays may contain only objects."); //$NON-NLS-1$
          }

          values.add(readObject(parser));
        }

        object.put(name, values);
      }
      else if (token == JsonToken.VALUE_STRING)
      {
        object.put(name, parser.getText());
      }
      else if (token == JsonToken.VALUE_TRUE || token == JsonToken.VALUE_FALSE)
      {
        object.put(name, Boolean.valueOf(parser.getBooleanValue()));
      }
      else if (token == JsonToken.VALUE_NULL)
      {
        object.put(name, null);
      }
      else
      {
        throw new CDORestException(400, "invalid-query-body", "A query body contains an unsupported value."); //$NON-NLS-1$
      }
    }

    return object;
  }

  private static String string(Map<String, Object> object, String name, boolean required)
  {
    Object value = object.get(name);
    if (value == null && !required)
    {
      return null;
    }

    if (!(value instanceof String) || required && ((String)value).isEmpty())
    {
      throw new CDORestException(400, "invalid-query-field", "A required query field is missing or has an invalid type."); //$NON-NLS-1$
    }

    return (String)value;
  }

  private static boolean bool(Map<String, Object> object, String name, boolean defaultValue)
  {
    Object value = object.get(name);
    if (value == null)
    {
      return defaultValue;
    }

    if (!(value instanceof Boolean))
    {
      throw new CDORestException(400, "invalid-query-field", "A query boolean field has an invalid type."); //$NON-NLS-1$
    }

    return ((Boolean)value).booleanValue();
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object value, String name)
  {
    if (!(value instanceof Map<?, ?>))
    {
      throw new CDORestException(400, "invalid-query-field", "The query field " + name + " must contain an object."); //$NON-NLS-1$
    }

    return (Map<String, Object>)value;
  }

  private static EClass asEClass(EClassifier classifier)
  {
    return classifier instanceof EClass ? (EClass)classifier : null;
  }

  private static EReference asEReference(EStructuralFeature feature)
  {
    return feature instanceof EReference ? (EReference)feature : null;
  }

  private static void rejectDelimiter(String value)
  {
    if (value.contains("|")) //$NON-NLS-1$
    {
      throw new CDORestException(400, "invalid-query-identifier", "Query identifiers cannot contain the native query delimiter."); //$NON-NLS-1$
    }
  }

  private static void rejectClassifierDelimiter(String value)
  {
    rejectDelimiter(value);

    if (value.indexOf('#') >= 0)
    {
      throw new CDORestException(400, "invalid-query-identifier", "A logical metamodel identity contains a reserved native query delimiter."); //$NON-NLS-1$
    }
  }

  /**
   * Holds the native language string and parameters produced from one validated request.
   *
   * @author Eike Stepper
   */
  private static final class Query
  {
    public final String queryString;

    public final Map<String, Object> parameters;

    public Query(String queryString, Map<String, Object> parameters)
    {
      this.queryString = queryString;
      this.parameters = parameters;
    }
  }

  /**
   * Enforces the ordinary REST request body bound while parsing query JSON.
   *
   * @author Eike Stepper
   */
  private static final class LimitedBodyInputStream extends FilterInputStream
  {
    private final long maximum;

    private long count;

    public LimitedBodyInputStream(InputStream input, long maximum)
    {
      super(input);
      this.maximum = maximum;
    }

    @Override
    public int read() throws IOException
    {
      int value = super.read();
      if (value != -1)
      {
        account(1);
      }

      return value;
    }

    @Override
    public int read(byte[] values, int offset, int length) throws IOException
    {
      int read = super.read(values, offset, length);
      if (read > 0)
      {
        account(read);
      }

      return read;
    }

    private void account(int amount)
    {
      count += amount;
      if (maximum != CDORestConfiguration.UNLIMITED && count > maximum)
      {
        throw new CDORestException(413, "request-size-limit", "The query body exceeds the configured request size limit."); //$NON-NLS-1$
      }
    }
  }
}
