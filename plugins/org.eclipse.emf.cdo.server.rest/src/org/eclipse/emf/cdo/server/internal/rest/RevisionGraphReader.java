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
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.model.CDOModelUtil;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;

import org.eclipse.emf.common.util.Enumerator;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EEnumLiteral;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Streams graph representations from canonical CDO revisions. It loads only the requested slices of many-valued
 * features, never serializes internal unloaded markers, and enforces the response limits in the service configuration.
 *
 * @author Eike Stepper
 */
final class RevisionGraphReader
{
  private final RepositoryRequestContext context;

  private final GraphOptions options;

  private final Set<CDOID> queued = new HashSet<>();

  private final Map<CDOID, GraphNode> graphNodes = new HashMap<>();

  private final Map<CDOID, GraphNode> expandedNodes = new HashMap<>();

  private final Deque<GraphNode> pending = new ArrayDeque<>();

  private final List<Truncation> truncations = new ArrayList<>();

  private long preparedValues;

  public RevisionGraphReader(RepositoryRequestContext context, GraphOptions options)
  {
    this.context = context;
    this.options = options;
  }

  public void writeObject(CDORestResponse response, CDOID rootID) throws IOException
  {
    InternalCDORevision revision = context.getRevision(rootID);
    if (revision == null)
    {
      throw new CDORestException(404, "unknown-object", "The requested object does not exist at the selected branch point.");
    }

    writeGraph(response, rootID, options.getContainmentDepth(), options.getReferenceDepth());
  }

  public void writeResource(CDORestResponse response, String path) throws IOException
  {
    InternalCDORevision node = resolveResource(path);
    if (node == null)
    {
      throw new CDORestException(404, "unknown-resource", "The requested resource path does not exist at the selected branch point.");
    }

    if (node.isResourceFolder())
    {
      writeFolder(response, node, path);
      return;
    }

    if (!node.isResource())
    {
      throw new CDORestException(404, "unknown-resource", "The requested path is not a CDO resource.");
    }

    writeGraph(response, node.getID(), options.getContainmentDepth(), options.getReferenceDepth());
  }

  private void writeGraph(CDORestResponse response, CDOID rootID, int containmentDepth, int referenceDepth) throws IOException
  {
    List<GraphNode> graph = prepareGraph(rootID, containmentDepth, referenceDepth);
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");

    JsonGenerator json = RestDispatcher.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeObjectFieldStart("$root");
    json.writeStringField("$ref", idString(rootID));
    json.writeEndObject();
    json.writeObjectFieldStart("$snapshot");
    json.writeStringField("branch", context.getBranch().getPathName());
    json.writeNumberField("timestamp", context.getBranchPoint().getTimeStamp());
    json.writeBooleanField("auditing", context.getRepository().isSupportingAudits());
    json.writeEndObject();
    json.writeArrayFieldStart("$objects");

    for (GraphNode graphNode : graph)
    {
      if (Thread.currentThread().isInterrupted())
      {
        throw new IOException("REST graph serialization was interrupted");
      }

      InternalCDORevision revision = context.getRevision(graphNode.id);
      if (revision != null)
      {
        writeRevision(json, revision, graphNode.containmentDepth, graphNode.referenceDepth);
      }
    }

    json.writeEndArray();
    json.writeArrayFieldStart("$truncated");

    for (Truncation truncation : truncations)
    {
      json.writeStartObject();
      json.writeStringField("object", idString(truncation.objectID));
      json.writeStringField("feature", truncation.feature);
      json.writeNumberField("available", truncation.available);
      json.writeNumberField("offset", truncation.offset);
      json.writeNumberField("returned", truncation.returned);

      if (truncation.nextOffset >= 0)
      {
        json.writeNumberField("nextOffset", truncation.nextOffset);
      }

      json.writeEndObject();
    }

    json.writeEndArray();
    json.writeEndObject();
    RestDispatcher.finish(json);
  }

  private List<GraphNode> prepareGraph(CDOID rootID, int containmentDepth, int referenceDepth)
  {
    List<GraphNode> graph = new ArrayList<>();
    enqueue(rootID, containmentDepth, referenceDepth);

    while (!pending.isEmpty())
    {
      GraphNode node = pending.removeFirst();
      queued.remove(node.id);

      GraphNode expanded = expandedNodes.get(node.id);
      if (expanded != null && expanded.containmentDepth >= node.containmentDepth && expanded.referenceDepth >= node.referenceDepth)
      {
        continue;
      }

      InternalCDORevision revision = context.getRevision(node.id);
      if (revision == null)
      {
        continue;
      }

      int maxGraphObjects = context.getConfiguration().getMaxGraphObjects();
      if (expanded == null && maxGraphObjects != CDORestConfiguration.UNLIMITED && graph.size() >= maxGraphObjects)
      {
        throw new CDORestException(413, "graph-limit-exceeded", "The requested graph exceeds the configured object limit."); //$NON-NLS-1$
      }

      if (expanded == null)
      {
        graph.add(graphNodes.get(node.id));
        expanded = new GraphNode(node.id, 0, 0);
        expandedNodes.put(node.id, expanded);
      }

      expanded.containmentDepth = Math.max(expanded.containmentDepth, node.containmentDepth);
      expanded.referenceDepth = Math.max(expanded.referenceDepth, node.referenceDepth);
      prepareRevision(revision, node.containmentDepth, node.referenceDepth);
    }

    return graph;
  }

  private void prepareRevision(InternalCDORevision revision, int containmentDepth, int referenceDepth)
  {
    CDOPermission permission = context.getPermission(revision);

    for (EStructuralFeature feature : revision.getEClass().getEAllStructuralFeatures())
    {
      if (feature.isTransient() //
          || feature.isVolatile() //
          || feature.isDerived() //
          || !options.includesFeature(feature.getName()) //
          || !isReadable(permission, feature))
      {
        continue;
      }

      if (feature.isMany())
      {
        int size = revision.size(feature);
        int start = Math.min(options.getCollectionOffset(), size);
        int end = collectionEnd(start, size);

        preparedValues += end - start;
        int maxGraphValues = context.getConfiguration().getMaxGraphValues();
        if (maxGraphValues != CDORestConfiguration.UNLIMITED && preparedValues > maxGraphValues)
        {
          throw new CDORestException(413, "graph-value-limit-exceeded", "The requested graph exceeds the configured collection-value limit."); //$NON-NLS-1$
        }

        if (end > start)
        {
          context.getRepository().ensureChunk(revision, feature, start, end);
        }

        CDOList values = revision.getListOrNull(feature);

        if (end > start && values == null)
        {
          throw new CDORestException(500, "revision-not-loaded", "The repository did not load the requested revision collection slice.");
        }

        for (int i = start; values != null && i < end; i++)
        {
          if (!values.isLoadedAt(i))
          {
            throw new CDORestException(500, "revision-not-loaded", "The repository did not load the requested revision collection slice.");
          }

          prepareValue(feature, values.get(i, false), containmentDepth, referenceDepth);
        }
      }
      else
      {
        Object value = revision.getValue(feature);

        // A null slot means the feature is unset, so expose its EMF default; explicit null is stored as NIL.
        prepareValue(feature, value == null ? feature.getDefaultValue() : value, containmentDepth, referenceDepth);
      }
    }
  }

  private void prepareValue(EStructuralFeature feature, Object value, int containmentDepth, int referenceDepth)
  {
    if (value == CDORevisionUtil.UNLOADED)
    {
      throw new CDORestException(500, "revision-not-loaded", "An unloaded revision value cannot be used for graph traversal.");
    }

    if (!(feature instanceof EReference))
    {
      if (value != null && value != CDORevisionData.NIL)
      {
        attributeString((EAttribute)feature, value);
      }

      return;
    }

    if (value == null || value == CDORevisionData.NIL || !(value instanceof CDOID) || CDOIDUtil.isNull((CDOID)value))
    {
      return;
    }

    EReference reference = (EReference)feature;
    if (reference.isContainment() ? containmentDepth > 0 : referenceDepth > 0)
    {
      CDOID targetID = (CDOID)value;

      enqueue(targetID, //
          reference.isContainment() ? containmentDepth - 1 : containmentDepth, //
          reference.isContainment() ? referenceDepth : referenceDepth - 1);
    }
  }

  private int collectionEnd(int start, int size)
  {
    int collectionLimit = options.getCollectionLimit();
    return collectionLimit == CDORestConfiguration.UNLIMITED ? size : (int)Math.min(size, (long)start + collectionLimit);
  }

  private void writeRevision(JsonGenerator json, InternalCDORevision revision, int containmentDepth, int referenceDepth) throws IOException
  {
    EClass eClass = revision.getEClass();
    EPackage ePackage = eClass.getEPackage();
    CDOPermission permission = context.getPermission(revision);
    json.writeStartObject();
    json.writeStringField("$id", idString(revision.getID()));
    json.writeObjectFieldStart("$type");
    json.writeStringField("package", ePackage.getNsURI());
    json.writeStringField("name", eClass.getName());
    json.writeEndObject();

    if (!options.getMetadata().isEmpty())
    {
      writeMetadata(json, revision, permission);
    }

    writeUnsetFeatures(json, revision, permission);

    json.writeObjectFieldStart("$features");
    CDORevisionData data = revision;

    for (EStructuralFeature feature : eClass.getEAllStructuralFeatures())
    {
      if (!feature.isTransient() //
          && !feature.isVolatile() //
          && !feature.isDerived() //
          && options.includesFeature(feature.getName()) //
          && isReadable(permission, feature))
      {
        writeFeature(json, revision, data, feature, containmentDepth, referenceDepth);
      }
    }

    json.writeEndObject();
    json.writeEndObject();
  }

  private void writeMetadata(JsonGenerator json, InternalCDORevision revision, CDOPermission permission) throws IOException
  {
    json.writeObjectFieldStart("$meta");

    if (options.includesMetadata("version"))
    {
      json.writeNumberField("version", revision.getVersion());
    }

    if (options.includesMetadata("branch"))
    {
      json.writeStringField("branch", revision.getBranch().getPathName());
    }

    if (options.includesMetadata("created"))
    {
      json.writeNumberField("created", revision.getTimeStamp());
    }

    if (options.includesMetadata("revised") && revision.getRevised() != CDORevision.UNSPECIFIED_DATE)
    {
      json.writeNumberField("revised", revision.getRevised());
    }

    if (options.includesMetadata("resource"))
    {
      json.writeStringField("resource", idString(revision.getResourceID()));
    }

    if (options.includesMetadata("container") && revision.getContainerID() instanceof CDOID)
    {
      json.writeStringField("container", idString((CDOID)revision.getContainerID()));
    }

    if (permission.isReadable() && options.includesMetadata("containerFeature"))
    {
      Object containerID = revision.getContainerID();
      if (containerID instanceof CDOID && !CDOIDUtil.isNull((CDOID)containerID))
      {
        InternalCDORevision container = context.getRevision((CDOID)containerID);
        if (container != null && context.getPermission(container).isReadable())
        {
          EReference containingReference = revision.getContainingReference(container.getEClass());
          if (containingReference != null)
          {
            json.writeStringField("containerFeature", containingReference.getName());
          }
        }
      }
    }

    if (options.includesMetadata("permission"))
    {
      json.writeStringField("permission", permission.name());
    }

    json.writeEndObject();
  }

  private void writeUnsetFeatures(JsonGenerator json, InternalCDORevision revision, CDOPermission permission) throws IOException
  {
    boolean started = false;

    for (EStructuralFeature feature : revision.getEClass().getEAllStructuralFeatures())
    {
      if (feature.isUnsettable() //
          && !feature.isTransient() //
          && !feature.isVolatile() //
          && !feature.isDerived() //
          && options.includesFeature(feature.getName()) //
          && isReadable(permission, feature) //
          && revision.getValue(feature) == null)
      {
        if (!started)
        {
          json.writeArrayFieldStart("$unset");
          started = true;
        }

        json.writeString(feature.getName());
      }
    }

    if (started)
    {
      json.writeEndArray();
    }
  }

  private boolean isReadable(CDOPermission permission, EStructuralFeature feature)
  {
    return permission.isReadable() || CDOModelUtil.isResourcePathFeature(feature);
  }

  private void writeFeature(JsonGenerator json, InternalCDORevision revision, CDORevisionData data, EStructuralFeature feature, int containmentDepth,
      int referenceDepth) throws IOException
  {
    json.writeFieldName(feature.getName());

    if (feature.isMany())
    {
      writeMany(json, revision, data, feature, containmentDepth, referenceDepth);
    }
    else
    {
      Object value = data.getValue(feature);
      writeValue(json, revision, feature, value == null ? feature.getDefaultValue() : value, containmentDepth, referenceDepth);
    }
  }

  private void writeMany(JsonGenerator json, InternalCDORevision revision, CDORevisionData data, EStructuralFeature feature, int containmentDepth,
      int referenceDepth) throws IOException
  {
    int size = data.size(feature);
    int start = Math.min(options.getCollectionOffset(), size);
    int end = collectionEnd(start, size);

    json.writeStartArray();

    CDOList list = data.getListOrNull(feature);
    if (end > start && list == null)
    {
      throw new CDORestException(500, "revision-not-loaded", "The repository did not load the requested revision collection slice.");
    }

    if (list != null)
    {
      for (int i = start; i < end; i++)
      {
        if (!list.isLoadedAt(i))
        {
          throw new CDORestException(500, "revision-not-loaded", "The repository did not load the requested revision collection slice.");
        }

        writeValue(json, revision, feature, list.get(i, false), containmentDepth, referenceDepth);
      }
    }

    json.writeEndArray();

    if (start > 0 || end < size)
    {
      truncations.add(new Truncation(revision.getID(), feature.getName(), size, start, end));
    }
  }

  private void writeValue(JsonGenerator json, InternalCDORevision source, EStructuralFeature feature, Object value, int containmentDepth, int referenceDepth)
      throws IOException
  {
    if (value == CDORevisionUtil.UNLOADED)
    {
      throw new CDORestException(500, "revision-not-loaded", "An unloaded revision value cannot be represented in a graph response.");
    }

    if (feature instanceof EReference)
    {
      if (value == null || value == CDORevisionData.NIL || value instanceof CDOID && CDOIDUtil.isNull((CDOID)value))
      {
        json.writeNull();
        return;
      }

      if (!(value instanceof CDOID))
      {
        throw new CDORestException(500, "invalid-revision-value", "A repository reference did not contain a CDO Object ID.");
      }

      CDOID targetID = (CDOID)value;
      json.writeStartObject();
      json.writeStringField("$ref", idString(targetID));
      json.writeEndObject();
      return;
    }

    writeAttributeValue(json, (EAttribute)feature, value);
  }

  private void writeAttributeValue(JsonGenerator json, EAttribute feature, Object value) throws IOException
  {
    if (value == CDORevisionData.NIL || value == null)
    {
      json.writeNull();
    }
    else if (feature.getEAttributeType() instanceof EEnum && value instanceof Integer)
    {
      EEnumLiteral literal = ((EEnum)feature.getEAttributeType()).getEEnumLiteral(((Integer)value).intValue());
      json.writeString(literal == null ? value.toString() : literal.getLiteral());
    }
    else if (value instanceof Boolean)
    {
      json.writeBoolean(((Boolean)value).booleanValue());
    }
    else if (value instanceof Byte || value instanceof Short || value instanceof Integer)
    {
      json.writeNumber(((Number)value).intValue());
    }
    else if (value instanceof Long || value instanceof BigInteger || value instanceof BigDecimal)
    {
      json.writeString(value.toString());
    }
    else if (value instanceof Float || value instanceof Double)
    {
      double number = ((Number)value).doubleValue();
      if (Double.isFinite(number))
      {
        json.writeNumber(number);
      }
      else
      {
        json.writeString(value.toString());
      }
    }
    else if (value instanceof Enumerator)
    {
      json.writeString(((Enumerator)value).getLiteral());
    }
    else
    {
      json.writeString(attributeString(feature, value));
    }
  }

  private InternalCDORevision resolveResource(String path)
  {
    CDOID rootID = context.getRepository().getRootResourceID();
    InternalCDORevision node = context.getRevision(rootID);
    if (node == null)
    {
      return null;
    }

    context.getPermission(node);

    if (path.isEmpty() || "/".equals(path))
    {
      return node;
    }

    String normalized = path.startsWith("/") ? path.substring(1) : path;

    for (String encodedSegment : normalized.split("/", -1))
    {
      String segment = RestDispatcher.decodePathSegment(encodedSegment);
      if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment))
      {
        throw new CDORestException(400, "invalid-resource-path", "Resource paths must not contain empty, '.' or '..' segments.");
      }

      boolean rootResource = rootID.equals(node.getID());
      if (!rootResource && !node.isResourceFolder())
      {
        return null;
      }

      EStructuralFeature nodesFeature = node.getEClass().getEStructuralFeature(rootResource ? "contents" : "nodes");
      if (nodesFeature == null || !nodesFeature.isMany())
      {
        throw new CDORestException(500, "invalid-resource-folder", "The repository resource folder has no node collection.");
      }

      int size = node.data().size(nodesFeature);
      InternalCDORevision child = null;
      int chunkSize = context.getConfiguration().getRevisionReferenceChunk();
      if (chunkSize == CDORevision.UNCHUNKED)
      {
        chunkSize = Math.max(1, size);
      }

      for (int start = 0; start < size;)
      {
        int end = (int)Math.min(size, (long)start + chunkSize);
        context.getRepository().ensureChunk(node, nodesFeature, start, end);

        CDOList nodes = node.data().getListOrNull(nodesFeature);
        if (nodes == null)
        {
          throw new CDORestException(500, "revision-not-loaded", "The repository did not load a resource namespace slice.");
        }

        for (int i = start; i < end; i++)
        {
          if (!nodes.isLoadedAt(i))
          {
            throw new CDORestException(500, "revision-not-loaded", "The repository did not load a resource namespace slice.");
          }

          Object value = nodes.get(i, false);
          if (value instanceof CDOID)
          {
            InternalCDORevision candidate = context.getRevision((CDOID)value);
            if (candidate != null)
            {
              context.getPermission(candidate);

              if (segment.equals(candidate.getResourceNodeName()))
              {
                child = candidate;
                break;
              }
            }
          }
        }

        if (child != null)
        {
          break;
        }

        start = end;
      }

      node = child;
      if (node == null)
      {
        return null;
      }
    }

    return node;
  }

  private void writeFolder(CDORestResponse response, InternalCDORevision folder, String path) throws IOException
  {
    List<FolderEntry> entries = new ArrayList<>();

    EStructuralFeature nodesFeature = folder.getEClass().getEStructuralFeature("nodes");
    int size = nodesFeature != null && nodesFeature.isMany() ? folder.data().size(nodesFeature) : 0;

    int start = Math.min(options.getCollectionOffset(), size);
    int end = collectionEnd(start, size);
    if (end > start)
    {
      context.getRepository().ensureChunk(folder, nodesFeature, start, end);

      CDOList nodes = folder.data().getListOrNull(nodesFeature);
      if (nodes == null)
      {
        throw new CDORestException(500, "revision-not-loaded", "The repository did not load a resource namespace slice.");
      }

      for (int i = start; i < end; i++)
      {
        if (!nodes.isLoadedAt(i))
        {
          throw new CDORestException(500, "revision-not-loaded", "The repository did not load a resource namespace slice.");
        }

        Object value = nodes.get(i, false);
        if (value instanceof CDOID)
        {
          InternalCDORevision child = context.getRevision((CDOID)value);
          if (child != null)
          {
            context.getPermission(child);
            entries.add(new FolderEntry(child));
          }
        }
      }
    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");

    JsonGenerator json = RestDispatcher.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("kind", "folder");
    json.writeStringField("id", idString(folder.getID()));
    json.writeStringField("path", path);

    if (options.includesMetadata("permission"))
    {
      json.writeStringField("permission", context.getPermission(folder).name());
    }

    json.writeObjectFieldStart("page");
    json.writeNumberField("offset", start);
    json.writeNumberField("returned", entries.size());
    json.writeNumberField("available", size);

    if (end < size)
    {
      json.writeNumberField("nextOffset", end);
    }

    json.writeEndObject();
    json.writeArrayFieldStart("children");

    for (FolderEntry entry : entries)
    {
      json.writeStartObject();
      json.writeStringField("name", entry.name);
      json.writeStringField("kind", entry.folder ? "folder" : "resource");
      json.writeStringField("id", idString(entry.id));
      json.writeEndObject();
    }

    json.writeEndArray();
    json.writeEndObject();
    RestDispatcher.finish(json);
  }

  private void enqueue(CDOID id, int containmentDepth, int referenceDepth)
  {
    GraphNode node = graphNodes.get(id);
    if (node == null)
    {
      node = new GraphNode(id, containmentDepth, referenceDepth);
      graphNodes.put(id, node);
      queued.add(id);
      pending.addLast(node);
      return;
    }

    if (containmentDepth > node.containmentDepth || referenceDepth > node.referenceDepth)
    {
      node.containmentDepth = Math.max(node.containmentDepth, containmentDepth);
      node.referenceDepth = Math.max(node.referenceDepth, referenceDepth);

      if (queued.add(id))
      {
        pending.addLast(node);
      }
    }
  }

  private static String attributeString(EAttribute feature, Object value)
  {
    try
    {
      return EcoreUtil.convertToString(feature.getEAttributeType(), value);
    }
    catch (RuntimeException ex)
    {
      throw new CDORestException(422, "unsupported-data-type", "An attribute value cannot be converted to its declared EMF data type.");
    }
  }

  private static String idString(CDOID id)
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
   * Captures a folder child before the response starts streaming.
   *
   * @author Eike Stepper
   */
  private static final class FolderEntry
  {
    public final CDOID id;

    public final String name;

    public final boolean folder;

    public FolderEntry(InternalCDORevision revision)
    {
      id = revision.getID();
      name = revision.getResourceNodeName();
      folder = revision.isResourceFolder();
    }
  }

  /**
   * Identifies one queued object and its remaining graph expansion budgets.
   *
   * @author Eike Stepper
   */
  private static final class GraphNode
  {
    public final CDOID id;

    public int containmentDepth;

    public int referenceDepth;

    public GraphNode(CDOID id, int containmentDepth, int referenceDepth)
    {
      this.id = id;
      this.containmentDepth = containmentDepth;
      this.referenceDepth = referenceDepth;
    }
  }

  /**
   * Describes a collection slice omitted by the request limit.
   *
   * @author Eike Stepper
   */
  private static final class Truncation
  {
    public final CDOID objectID;

    public final String feature;

    public final int available;

    public final int offset;

    public final int returned;

    public final int nextOffset;

    public Truncation(CDOID objectID, String feature, int available, int offset, int end)
    {
      this.objectID = objectID;
      this.feature = feature;
      this.available = available;
      this.offset = offset;
      returned = end - offset;
      nextOffset = end < available ? end : -1;
    }
  }
}
