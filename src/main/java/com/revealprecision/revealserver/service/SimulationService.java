package com.revealprecision.revealserver.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.revealprecision.revealserver.api.v1.dto.factory.LocationResponseFactory;
import com.revealprecision.revealserver.api.v1.dto.factory.LocationResponsesFromProjectionsFactory;
import com.revealprecision.revealserver.api.v1.dto.factory.OrganizationResponseFactory;
import com.revealprecision.revealserver.api.v1.dto.factory.RasterDatasetResponseFactory;
import com.revealprecision.revealserver.api.v1.dto.request.DatasetLocationsRequest;
import com.revealprecision.revealserver.api.v1.dto.request.DeleteDatasetRequest;
import com.revealprecision.revealserver.api.v1.dto.request.UpdateDatasetRequest;
import com.revealprecision.revealserver.api.v1.dto.request.UpdateSimulationMetadataRequest;
import com.revealprecision.revealserver.api.v1.dto.request.SimulationDatasetRequest;
import com.revealprecision.revealserver.api.v1.dto.response.*;
import com.revealprecision.revealserver.enums.DatasetType;
import com.revealprecision.revealserver.exceptions.NotFoundException;
import com.revealprecision.revealserver.persistence.domain.*;
import com.revealprecision.revealserver.persistence.projection.AggregateWithTagProjection;
import com.revealprecision.revealserver.persistence.projection.LocationDetailsProjection;
import com.revealprecision.revealserver.persistence.projection.LocationWithAncestryProjection;
import com.revealprecision.revealserver.persistence.projection.LocationWithMetadataProjection;
import com.revealprecision.revealserver.persistence.projection.TagYearAggregateDateProjection;
import com.revealprecision.revealserver.persistence.projection.TagYearRangeAggregateDateProjection;
import com.revealprecision.revealserver.persistence.repository.ImportAggregateByDateRepository;
import com.revealprecision.revealserver.persistence.repository.LocationRelationshipRepository;
import com.revealprecision.revealserver.persistence.repository.MapLayerRepository;
import com.revealprecision.revealserver.persistence.repository.PlanRepository;
import com.revealprecision.revealserver.persistence.repository.SimulationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.lucene.search.join.ScoreMode;
import org.elasticsearch.action.search.SearchRequest;
import org.elasticsearch.action.search.SearchResponse;
import org.elasticsearch.client.RequestOptions;
import org.elasticsearch.client.RestHighLevelClient;
import org.elasticsearch.common.geo.ShapeRelation;
import org.elasticsearch.common.geo.builders.EnvelopeBuilder;
import org.elasticsearch.index.query.*;
import org.elasticsearch.script.Script;
import org.elasticsearch.script.ScriptType;
import org.elasticsearch.search.SearchHit;
import org.elasticsearch.search.builder.SearchSourceBuilder;
import org.locationtech.jts.geom.Coordinate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.transaction.Transactional;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class SimulationService {

    private final SimulationRepository simulationRepository;
    private final PlanRepository planRepository;
    private final EntityTagService entityTagService;
    private final LocationService locationService;
    private final RestHighLevelClient client;
    private final LocationHierarchyService locationHierarchyService;
    private final EntityFilterEsService filterEsService;
    private final ObjectMapper objectMapper;
    private final PlanAssignmentService planAssignmentService;
    private final LocationRelationshipRepository locationRelationshipRepository;
    private final LocationBusinessStatusService locationBusinessStatusService;
    private final ImportAggregateByDateRepository importAggregateByDateRepository;
    private final MapLayerRepository mapLayerRepository;

    private final String DEFAULT_BORDER_COLOR = "#000000";

    @Value("${reveal.elastic.index-name}")
    private final String elasticIndex;

    @Transactional
    public Simulation getOrCreateSimulationByPlanId(UUID planId) {
        return simulationRepository.findByPlanIdentifier(planId).orElseGet(() -> {
            Plan plan = planRepository.findById(planId)
                    .orElseThrow(() -> new NotFoundException("Plan not found with ID: " + planId));

            Simulation newSimulation = Simulation.builder()
                    .plan(plan)
                    .datasets(new ArrayList<>())
                    .rasterDatasets(new ArrayList<>())
                    .build();

            return simulationRepository.save(newSimulation);
        });
    }

    public String filterDatasetsPerAdminLevel(SimulationDatasetRequest request) {
        SimulationRequest saved = filterEsService.saveSimulationDatasetRequest(request);
        return saved.getIdentifier().toString();
    }

    @Transactional
    public SimulationResponse getSimulationWithTargetAreas(UUID planId) {
        Simulation s = getOrCreateSimulationByPlanId(planId);

        List<LocationWithAncestryProjection> l =
            locationService.getAllTargetAreasOfPlan(planId, s.getPlan().getPlanTargetType().getGeographicLevel().getName());

        List<LocationResponse> locationsResponse = l.stream()
                .map(loc ->
                    LocationResponseFactory.fromEntityWithPopulationAndAncestry(loc.getLocation(), loc.getAncestry().toString(),
                        loc.getNumberOfTeams())).collect(Collectors.toList());

        Map<UUID, UUID> datasetToEntityTagMap = s.getDatasets().stream()
            .filter(d -> d.getEntityTag() != null)
            .collect(Collectors.toMap(
                Dataset::getIdentifier,
                d -> d.getEntityTag().getIdentifier(),
                (a, b) -> a
            ));

        // Get year ranges per entityTag
        List<UUID> entityTagIds = new ArrayList<>(datasetToEntityTagMap.values());

        List<DataSetYearRangeResponse> dataSetYearRange = new ArrayList<>();

        if (!entityTagIds.isEmpty()) {

            // entityTagId -> TagYearRangeProjection
            Map<UUID, TagYearRangeAggregateDateProjection> yearRangeByEntityTagId =
                importAggregateByDateRepository
                    .findYearRangePerTag(
                        s.getPlan().getLocationHierarchy().getIdentifier().toString(),
                        entityTagIds.stream().map(UUID::toString).collect(Collectors.toList())
                        )
                    .stream()
                    .collect(Collectors.toMap(
                        p -> UUID.fromString(p.getTagIdentifier()),
                        p -> p,
                        (a, b) -> a
                    ));

            // Build List<DataSetYearRangeResponse> with datasetId
            dataSetYearRange = s.getDatasets().stream()
                .filter(d -> d.getEntityTag() != null)
                .map(dataset -> {
                    UUID entityTagId = datasetToEntityTagMap.get(dataset.getIdentifier());
                    TagYearRangeAggregateDateProjection projection = yearRangeByEntityTagId.get(entityTagId);

                    return DataSetYearRangeResponse.builder()
                        .datasetId(dataset.getIdentifier())
                        .maxYear(projection != null ? projection.getMaxYear() : null)
                        .minYear(projection != null ? projection.getMinYear() : null)
                        .build();
                })
                .collect(Collectors.toList());
        }

        return SimulationResponse.builder()
            .identifier(s.getIdentifier())
            .datasets(s.getDatasets())
            .rasterDatasets(RasterDatasetResponseFactory.fromEntityList(s.getRasterDatasets()))
            .targetAreas(locationsResponse)
            .datSetYearRange(dataSetYearRange)
            .metadata(s.getMetadata())
            .build();
    }

    // Sets the given metadata keys on the simulation; a key with a null value is removed
    @Transactional
    public Simulation updateSimulationMetadata(UpdateSimulationMetadataRequest request) {
        Simulation simulation = simulationRepository.findById(request.getSimulationId()).orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));
        Map<String, Object> metadata = simulation.getMetadata() == null ? new HashMap<>() : new HashMap<>(simulation.getMetadata());
        if (request.getMetadata() != null) {
            request.getMetadata().forEach((key, value) -> {
                if (value == null) {
                    metadata.remove(key);
                } else {
                    metadata.put(key, value);
                }
            });
        }
        simulation.setMetadata(metadata);
        return simulationRepository.save(simulation);
    }

    @Transactional
    public Simulation updateSimulationDataset(UpdateDatasetRequest request) {
        Simulation simulation = simulationRepository.findById(request.getSimulationId()).orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));

        if (request.getDatasetType() == null || request.getDatasetType() == DatasetType.JSON) {
            Dataset dataset = simulation.getDatasets().stream()
                .filter(d -> d.getIdentifier().equals(request.getDatasetId()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Dataset not found with ID: " + request.getDatasetId()));

            dataset.setName(Objects.requireNonNullElse(request.getName(), dataset.getName()));
            dataset.setHexColor(Objects.requireNonNullElse(request.getHexColor(), dataset.getHexColor()));
            dataset.setLineWidth(Objects.requireNonNullElse(request.getLineWidth(), dataset.getLineWidth()));
            dataset.setBorderColor(Objects.requireNonNullElse(request.getBorderColor(), dataset.getBorderColor()));
            dataset.setMetadata(Objects.requireNonNullElse(request.getMetadata(), dataset.getMetadata()));

            return simulationRepository.save(simulation);

        } else if (request.getDatasetType() == DatasetType.RASTER) {
            RasterDataset rasterDataset = simulation.getRasterDatasets().stream()
                .filter(d -> d.getIdentifier().equals(request.getDatasetId()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Raster dataset not found with ID: " + request.getDatasetId()));

            rasterDataset.setName(Objects.requireNonNullElse(request.getName(), rasterDataset.getName()));
            rasterDataset.setColorRamp(Objects.requireNonNullElse(request.getHexColor(), rasterDataset.getColorRamp()));
            rasterDataset.setMetadata(Objects.requireNonNullElse(request.getMetadata(), rasterDataset.getMetadata()));

            return simulationRepository.save(simulation);

        } else {
            throw new IllegalArgumentException("Invalid dataset type");
        }
    }

    @Transactional
    public Simulation deleteSimulationDataset(DeleteDatasetRequest request) {
        Simulation simulation = simulationRepository.findById(request.getSimulationId())
            .orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));

        Set<UUID> datasetsToRemove = new HashSet<>(request.getDatasetId());
        simulation.getDatasets().removeIf(d -> datasetsToRemove.contains(d.getIdentifier()));
        simulation.getRasterDatasets().removeIf(d -> datasetsToRemove.contains(d.getIdentifier()));
        return simulationRepository.save(simulation);
    }

    public SseEmitter getDatasetDataForLocationsES(String requestId) {
        SimulationRequest simulationRequest = filterEsService.getSimulationRequestById(requestId).orElseThrow(() -> new NotFoundException("x"));
        SimulationDatasetRequest request = simulationRequest.getDatasetRequest();
//        UUID defaultHierarchyId = locationHierarchyService.getDefaultHierarchy().getIdentifier();
        //TODO: check if this ID exists, if not throw exception
        Simulation simulation = simulationRepository.findById(request.getSimulationId()).orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));

        LocationHierarchy locationHierarchy = simulation.getPlan().getLocationHierarchy();
        List<LocationDetailsProjection> locationDetailsProjections = locationService.getLocationsWithPropertiesForAdminLevel(request.getParentAdminLevel(),
            locationHierarchy.getIdentifier(), simulation.getPlan().getIdentifier());

        List<String> locationsIds = locationDetailsProjections.stream().map(LocationDetailsProjection::getLocationId).collect(Collectors.toList());
        List<UUID> tagsIds = simulation.getDatasets()
            .stream()
            .filter(dataset -> dataset.getEntityTag() != null && simulation.getDatasets().stream().map(Dataset::getIdentifier).collect(Collectors.toList()).contains(dataset.getIdentifier()))
            .map(dataset -> dataset.getEntityTag().getIdentifier())
            .collect(Collectors.toList());
        List<AggregateWithTagProjection> tags = entityTagService.getValuesForTagAndLocations(tagsIds, locationsIds);
        Map<String, List<EntityMetadataResponse>> metadataMap = tags.stream()
            .collect(Collectors.groupingBy(
                AggregateWithTagProjection::getLocationIdentifier,
                Collectors.mapping(
                    tag -> new EntityMetadataResponse(
                        getRequestedValue(tag),
                        tag.getTag().getTag(),
                        tag.getEventType(),
                        simulation.getDatasets().stream().filter(dataset -> dataset.getEntityTag() != null && dataset.getEntityTag().getIdentifier().equals(tag.getTag().getIdentifier())).findFirst().get().getIdentifier()
                    ),
                    Collectors.toList()
                )
            ));

        SseEmitter emitter = new SseEmitter(180000L);
        ExecutorService sseExecutor = Executors.newScheduledThreadPool(2);

        sseExecutor.execute(() -> {
            try {
                final int BATCH_SIZE = 100;

                List<List<String>> batches = getBatches(locationsIds, BATCH_SIZE);

                for (List<String> batch : batches) {
                    SearchSourceBuilder query = buildLocationWithoutMetadataQuery(batch, locationHierarchy.getIdentifier(), new ArrayList<String>());
                    List<LocationResponse> results = executeSearch(query, locationHierarchy.getIdentifier());
                    List<LocationResponse> locationsTransformed = results.stream().peek(locationResponse -> {
                        var locationId = locationResponse != null ? locationResponse.getIdentifier() : null;

                        if (locationId != null) {
                            List<EntityMetadataResponse> metadata = metadataMap.getOrDefault(locationId.toString(), new ArrayList<>());
                            var properties = locationResponse.getProperties();
                            Optional<LocationDetailsProjection> projection = locationDetailsProjections.stream().filter(p -> p.getLocationId().equals(locationId.toString())).findFirst();
                            projection.ifPresent(locationDetailsProjection -> {
                                properties.setChildrenNumber(locationDetailsProjection.getChildrenCount());
                                properties.setParentIdentifier(UUID.fromString(locationDetailsProjection.getParentLocationId()));
                                properties.setId(locationDetailsProjection.getLocationId());
                                properties.setAssigned(locationDetailsProjection.getAssigned());
                                properties.setMetadata(metadata);
                                try {
                                    if(locationDetailsProjection.getPopulationData() != null){
                                        properties.setPopulation(objectMapper.readValue(locationDetailsProjection.getPopulationData(), PopulationResponseData.class));
                                    }
                                } catch (JsonProcessingException e) {
                                    properties.setPopulation(null);
                                }

                            });
                            locationResponse.setProperties(properties);
                        }
                    }).collect(Collectors.toList());

                    emitter.send(SseEmitter.event()
                        .name("message")
                        .data(locationsTransformed)
                        .reconnectTime(3000L));

                    Thread.sleep(100);
                }
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            } finally {
                sseExecutor.shutdown();
            }
        });

        return emitter;
    }

    public SseEmitter getDatasetDataForLocations(String requestId) {
        SimulationRequest simulationRequest = filterEsService.getSimulationRequestById(requestId).orElseThrow(() -> new NotFoundException("x"));
        SimulationDatasetRequest request = simulationRequest.getDatasetRequest();
//        UUID defaultHierarchyId = locationHierarchyService.getDefaultHierarchy().getIdentifier();
        //TODO: check if this ID exists, if not throw exception
        Simulation simulation = simulationRepository.findById(request.getSimulationId()).orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));

        LocationHierarchy locationHierarchy = simulation.getPlan().getLocationHierarchy();
        List<LocationDetailsProjection> locationDetailsProjections = locationService.getLocationsWithPropertiesForAdminLevel(request.getParentAdminLevel(),
                                                locationHierarchy.getIdentifier(), simulation.getPlan().getIdentifier());

        List<String> locationsIds = locationDetailsProjections.stream().map(LocationDetailsProjection::getLocationId).collect(Collectors.toList());

        Map<String, LocationDetailsProjection> locationDetailsMap = locationDetailsProjections
            .stream()
            .collect(Collectors.toMap(
                LocationDetailsProjection::getLocationId,
                projection -> projection,
                (a, b) -> a
            ));

        Map<String, UUID> datasetTagMap = simulation.getDatasets().stream()
            .filter(d -> d.getEntityTag() != null)
            .collect(Collectors.toMap(
                dataset -> dataset.getEntityTag().getTag(),
                Dataset::getIdentifier,
                (a, b) -> a
            ));

        Map<String, UUID> tagsMap = simulation.getDatasets().stream()
            .filter(d -> d.getEntityTag() != null)
            .collect(Collectors.toMap(
                dataset -> dataset.getEntityTag().getTag(),
                dataset -> dataset.getEntityTag().getIdentifier(),
                (a, b) -> a
            ));

        Map<UUID, UUID> dataSetETagIdMap = simulation.getDatasets().stream()
            .filter(d -> d.getEntityTag() != null)
            .collect(Collectors.toMap(
                Dataset::getIdentifier,
                dataset -> dataset.getEntityTag().getIdentifier(),
                (a, b) -> a
            ));

        List<EntityTag> userEntityTags = getUserEntityTags(simulation, request.getUserDatasetIds(), request.getUserTagNames());
        if(CollectionUtils.isNotEmpty(userEntityTags)){
            userEntityTags.forEach( entityTag -> {
                tagsMap.put(entityTag.getTag(),entityTag.getIdentifier());

                Dataset tmp = new  Dataset();
                tmp.setIdentifier(entityTag.getIdentifier());
                tmp.setEntityTag(entityTag);
                simulation.getDatasets().add(tmp);

                datasetTagMap.put(entityTag.getTag(),entityTag.getIdentifier());

                dataSetETagIdMap.put(entityTag.getIdentifier(),entityTag.getIdentifier());

            });
        }

        String planIdentifier = getPlanIdentifierFilter(simulation);

        Map<UUID,Integer> latestDataYearByTags = getLatestDataYearByTagsID( locationHierarchy.getIdentifier().toString(),
            new ArrayList<>(tagsMap.values()), planIdentifier);

        Map<UUID, Integer> dataSetYearFilter = new HashMap<>();

        if(request.getDataSetYearFilter() != null){
            for(var entry : request.getDataSetYearFilter().entrySet()){
                if(dataSetETagIdMap.containsKey(UUID.fromString(entry.getKey()))){
                    dataSetYearFilter.put(dataSetETagIdMap.get(UUID.fromString(entry.getKey())), entry.getValue());
                }
            }
        }
        else {
            dataSetYearFilter  = latestDataYearByTags;
        }

        final Map<UUID, Integer> computedDataSetYearFilter = dataSetYearFilter;

        Map<String, List<EntityMetadataResponse>> metadataMap =
            fetchLocationsMetaData( locationHierarchy.getIdentifier(), datasetTagMap, locationsIds, computedDataSetYearFilter,
                planIdentifier);

        SseEmitter emitter = new SseEmitter(180000L);
        ExecutorService sseExecutor = Executors.newScheduledThreadPool(2);

        sseExecutor.execute(() -> {
            try {
                final int BATCH_SIZE = 100;

                List<List<String>> batches = getBatches(locationsIds, BATCH_SIZE);

                for (List<String> batch : batches) {

                    List<LocationResponse> results = fetchLocationsWithGeometry(batch, locationHierarchy.getIdentifier());

                    List<LocationResponse> locationsTransformed = results.stream().peek(locationResponse -> {
                            var locationId = locationResponse != null ? locationResponse.getIdentifier() : null;

                            if (locationId != null) {
                                List<EntityMetadataResponse> metadata = metadataMap.getOrDefault(locationId.toString(), new ArrayList<>());
                                var properties = locationResponse.getProperties();

                                if(locationDetailsMap.containsKey(locationId.toString())){
                                    LocationDetailsProjection locationDetailsProjection = locationDetailsMap.get(locationId.toString());

                                    properties.setChildrenNumber(locationDetailsProjection.getChildrenCount());
                                    properties.setParentIdentifier(UUID.fromString(locationDetailsProjection.getParentLocationId()));
                                    properties.setId(locationDetailsProjection.getLocationId());
                                    properties.setAssigned(locationDetailsProjection.getAssigned());
                                    properties.setParent(properties.getParentIdentifier());
                                    properties.setMetadata(metadata);
                                    try {
                                        if(locationDetailsProjection.getPopulationData() != null){
                                            properties.setPopulation(objectMapper.readValue(locationDetailsProjection.getPopulationData(), PopulationResponseData.class));
                                        }
                                    } catch (JsonProcessingException e) {
                                        properties.setPopulation(null);
                                    }
                                }
                                locationResponse.setProperties(properties);
                            }

                    }).filter( locationResponse -> locationResponse.getType() != null &&  locationResponse.getGeometry() != null)
                    .collect(Collectors.toList());

                    emitter.send(SseEmitter.event()
                        .name("message")
                        .data(locationsTransformed)
                        .reconnectTime(3000L));

                    Thread.sleep(100);
                }

                emitter.send(SseEmitter.event()
                    .name("complete")
                    .data("done"));

                emitter.complete();

            } catch (Exception e) {
                log.error("SSE error for requestId: {}", requestId, e);
                emitter.completeWithError(e);
            } finally {
                sseExecutor.shutdown();
            }
        });

        return emitter;
    }

    // Resolves user-supplied tags by identifier and/or by tag name, de-duplicated by identifier.
    // Name lookup is scoped to the simulation plan's instance; falls back to a global lookup
    // only when the plan has no instance.
    private List<EntityTag> getUserEntityTags(Simulation simulation, List<UUID> userDatasetIds, List<String> userTagNames) {
        Map<UUID, EntityTag> result = new LinkedHashMap<>();

        if (CollectionUtils.isNotEmpty(userDatasetIds)) {
            entityTagService.findEntityTagsByIdentifierIn(userDatasetIds)
                .forEach(entityTag -> result.putIfAbsent(entityTag.getIdentifier(), entityTag));
        }

        if (CollectionUtils.isNotEmpty(userTagNames)) {
            Set<String> names = new HashSet<>(userTagNames);
            Collection<EntityTag> tagsByName = entityTagService.getEntityTagsByTagNames(names);
            tagsByName.forEach(entityTag -> result.putIfAbsent(entityTag.getIdentifier(), entityTag));
        }

        return new ArrayList<>(result.values());
    }

    private String getRefenceTagName(String aggregateTagName) {
        String[] parts = aggregateTagName.split("-(?=[^-]+$)");
        return parts[0].toLowerCase();
    }


    private Double getValueByAggregationType(String tagName, LocationWithMetadataProjection row) {
        String[] parts = tagName.split("-(?=[^-]+$)");
        if (parts.length != 2) return row.getSum();

        switch (parts[1].toLowerCase()) {
            case "sum":    return row.getSum();
            case "avg":    return row.getAvg();
            case "median": return row.getMedian();
            case "min":    return row.getMin();
            case "max":    return row.getMax();
            default:       return row.getSum();
        }
    }

    public List<LocationResponse> getDatasetDataForLocationsES(DatasetLocationsRequest request) {

//        UUID defaultHierarchyId = locationHierarchyService.getDefaultHierarchy().getIdentifier();
        Simulation simulation = simulationRepository.findById(request.getSimulationId())
            .orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));

        LocationHierarchy locationHierarchy = simulation.getPlan().getLocationHierarchy();

        List<LocationDetailsProjection> locationDetailsProjections = locationService.getAllLocationDirectChildrenWithDetails(
            request.getParentLocationId(), locationHierarchy.getIdentifier(), simulation.getPlan().getIdentifier());

        List<String> locationsIds = locationDetailsProjections.stream()
            .map(LocationDetailsProjection::getLocationId)
            .collect(Collectors.toList());

        Map<String, UUID> tagsMap = buildTagsMap(simulation, request.getDatasetsIds());

        Map<String, List<EntityMetadataResponse>> metadataMap = request.getCampaignManagementFeatures()
            ? Collections.emptyMap()
            : fetchMetadata(simulation, request.getDatasetsIds(), locationsIds);

        List<LocationResponse> locations;
        if (request.getIncludeGeometry()) {
            locations = fetchLocationsWithGeometryES(locationHierarchy.getIdentifier(), tagsMap, locationsIds);

        } else {
            locations = new ArrayList<>();
        }

        Map<String, LocationResponse> locationsMap = locations.stream()
            .collect(Collectors.toMap(loc -> loc.getIdentifier().toString(), loc -> loc,
                (existing, duplicate) -> existing));

        setLocationProperties(locationDetailsProjections).forEach(locationWithoutGeometry -> {
            LocationResponse location = locationsMap.get(locationWithoutGeometry.getIdentifier().toString());
            if (location != null) {
                String locationName = location.getProperties() != null ? location.getProperties().getName() : null;
                location.setProperties(locationWithoutGeometry.getProperties());
                location.getProperties().setName(locationName);
            } else {
                locations.add(locationWithoutGeometry);
            }
        });

        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        if (request.getCampaignManagementFeatures()) {
            tasks.add(CompletableFuture.runAsync(() -> applyPlanAssignments(locations, simulation)));
            tasks.add(CompletableFuture.runAsync(() -> applyBusinessStatus(locations, locationHierarchy.getIdentifier(), simulation)));
        } else {
            tasks.add(CompletableFuture.runAsync(() -> applyMetadataAndPopulationData(locations, metadataMap, locationDetailsProjections)));
            tasks.add(CompletableFuture.runAsync(() -> applyStructureCounts(locations, locationHierarchy.getIdentifier())));
        }
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();


        return locations;
    }

      // Used only for polygons, structures need to be fetched by bbox
    public List<LocationResponse> getDatasetDataForLocations(DatasetLocationsRequest request) {

//        UUID defaultHierarchyId = locationHierarchyService.getDefaultHierarchy().getIdentifier();
        Simulation simulation = simulationRepository.findById(request.getSimulationId())
                .orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));

        LocationHierarchy locationHierarchy = simulation.getPlan().getLocationHierarchy();

        List<LocationDetailsProjection> locationDetailsProjections = locationService.getAllLocationDirectChildrenWithDetails(
                request.getParentLocationId(), locationHierarchy.getIdentifier(), simulation.getPlan().getIdentifier());

        List<String> locationsIds = locationDetailsProjections.stream()
                .map(LocationDetailsProjection::getLocationId)
                .collect(Collectors.toList());

        Map<String, UUID> tagsMap = buildTagsMap(simulation, request.getDatasetsIds());

        List<EntityTag> userEntityTags = getUserEntityTags(simulation, request.getUserDatasetIds(), request.getUserTagNames());
        if(CollectionUtils.isNotEmpty(userEntityTags)){
            userEntityTags.forEach( entityTag -> {
                tagsMap.put(entityTag.getTag(),entityTag.getIdentifier());

                Dataset tmp = new  Dataset();
                tmp.setIdentifier(entityTag.getIdentifier());
                tmp.setEntityTag(entityTag);
                simulation.getDatasets().add(tmp);

            });
        }

        Map<UUID,UUID> datasetTagIdMap = new HashMap<>();

        simulation.getDatasets()
            .stream()
            .filter(ds -> ds.getEntityTag() != null)
            .forEach( ds -> {
                EntityTag et = ds.getEntityTag();
                if (et.isAggregate()) {
                    datasetTagIdMap.put(ds.getIdentifier() , ds.getEntityTag().getReferencedTag());
                } else {
                    datasetTagIdMap.put(ds.getIdentifier() , ds.getEntityTag().getIdentifier());
                }
            });


        List<LocationResponse> locations;

        if(MapUtils.isEmpty( request.getDataSetYearFilter())){
            List<UUID> tagsIds = simulation.getDatasets()
                .stream()
                .filter(ds -> ds.getEntityTag() != null)
                .map( ds -> {
                    EntityTag et = ds.getEntityTag();
                    if (et.isAggregate()) {
                        return ds.getEntityTag().getReferencedTag();
                    } else {
                        return ds.getEntityTag().getIdentifier();
                    }
                })
                .collect(Collectors.toList());
            request.setDataSetYearFilter(getLatestDataYearByTagsID(locationHierarchy.getIdentifier().toString(),
                tagsIds, getPlanIdentifierFilter(simulation)));
        }
        else{


            Map<UUID,Integer> eTagYearMap = new HashMap<>();

            for (Map.Entry<UUID, Integer> entry : request.getDataSetYearFilter().entrySet()) {
                if(datasetTagIdMap.containsKey(entry.getKey())){
                  eTagYearMap.put(datasetTagIdMap.get(entry.getKey()), entry.getValue() );
                }
            }
            request.setDataSetYearFilter(eTagYearMap);
        }

        Map<String, List<EntityMetadataResponse>> metadataMap = (request.getCampaignManagementFeatures() && !BooleanUtils.isTrue(request.getIncludeLocationMetadata()))
              ? Collections.emptyMap()
              : fetchLocationsMetaData(locationHierarchy.getIdentifier(),
                  tagsMap, locationsIds, request.getDataSetYearFilter(), getPlanIdentifierFilter(simulation));

        if (request.getIncludeGeometry()) {
            locations = fetchLocationsWithGeometry(locationsIds, locationHierarchy.getIdentifier());


            Map<String, LocationResponse> locationsMap = locations.stream()
                .collect(Collectors.toMap(loc -> loc.getIdentifier().toString(), loc -> loc,
                    (existing, duplicate) -> existing));

            setLocationProperties(locationDetailsProjections).forEach(locationWithoutGeometry -> {
                LocationResponse location = locationsMap.get(locationWithoutGeometry.getIdentifier().toString());
                if (location != null) {
                    String locationName = location.getProperties() != null ? location.getProperties().getName() : null;
                    location.setProperties(locationWithoutGeometry.getProperties());
                    location.getProperties().setName(locationName);
                } else {
                    locations.add(locationWithoutGeometry);
                }
            });

        } else {
            locations = new ArrayList<>();
        }

        Map<String, LocationResponse> locationsMap = locations.stream()
                .collect(Collectors.toMap(loc -> loc.getIdentifier().toString(), loc -> loc,
                    (existing, duplicate) -> existing));

        setLocationProperties(locationDetailsProjections).forEach(locationWithoutGeometry -> {
            LocationResponse location = locationsMap.get(locationWithoutGeometry.getIdentifier().toString());
            if (location != null) {
                String locationName = location.getProperties() != null ? location.getProperties().getName() : null;
                location.setProperties(locationWithoutGeometry.getProperties());
                location.getProperties().setName(locationName);
            } else {
                locations.add(locationWithoutGeometry);
            }
        });

        List<CompletableFuture<Void>> tasks = new ArrayList<>();

        if(BooleanUtils.isTrue(request.getIncludeLocationMetadata()) && BooleanUtils.isTrue(request.getIncludeTeamsInformation())){
            tasks.add(CompletableFuture.runAsync(() -> applyPlanAssignments(locations, simulation)));
            tasks.add(CompletableFuture.runAsync(() -> applyBusinessStatus(locations, locationHierarchy.getIdentifier(), simulation)));
            tasks.add(CompletableFuture.runAsync(() -> applyMetadataAndPopulationData(locations,metadataMap, locationDetailsProjections)));
            tasks.add(CompletableFuture.runAsync(() -> applyStructureCounts(locations, locationHierarchy.getIdentifier())));
        }
        else{
            if (request.getCampaignManagementFeatures()) {
                tasks.add(CompletableFuture.runAsync(() -> applyPlanAssignments(locations, simulation)));
                tasks.add(CompletableFuture.runAsync(() -> applyBusinessStatus(locations, locationHierarchy.getIdentifier(), simulation)));
            } else {
                tasks.add(CompletableFuture.runAsync(() -> applyMetadataAndPopulationData(locations,metadataMap, locationDetailsProjections)));
                tasks.add(CompletableFuture.runAsync(() -> applyStructureCounts(locations, locationHierarchy.getIdentifier())));
            }
        }

        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();

        return locations.stream().filter(
            l -> l.getType() != null && l.getGeometry() != null
        ).collect(Collectors.toList());
    }

    private DataSetYearRangeResponse getYearRangeByTagId(String locationHierarchyId,String tagId, Dataset dataset ) {
        DataSetYearRangeResponse dataSetYearRange = importAggregateByDateRepository.findYearRangePerTag(locationHierarchyId,
                tagId)
            .map(tag ->  DataSetYearRangeResponse.builder()
                .datasetId( dataset.getIdentifier())
                .minYear(tag.getMinYear())
                .maxYear(tag.getMaxYear())
                .build()  )
            .orElseGet( () -> DataSetYearRangeResponse.builder()
                .datasetId( dataset.getIdentifier())
                .minYear(0)
                .maxYear(0)
                .build() );

        return dataSetYearRange;
    }

    @Transactional
    public SimulationDatasetResponse addDatasetToSimulation(SimulationDatasetRequest request) {
        Simulation simulation = simulationRepository.findById(request.getSimulationId())
                .orElseThrow(() -> new NotFoundException("Simulation not found with ID: " + request.getSimulationId()));


        if(request.getDatasetType() == null || request.getDatasetType() == DatasetType.JSON){
            LocationHierarchy locationHierarchy = simulation.getPlan().getLocationHierarchy();
            boolean returnLocationData = request.getParentLocationId() != null;
            EntityTag tagForDataset;
            List<AggregateWithTagProjection> tags = Collections.emptyList();
            if (returnLocationData) {
                List<String> locationsIds = locationService.getAllLocationDirectChildren(request.getParentLocationId(), locationHierarchy.getIdentifier())
                    .stream().map(UUID::toString).collect(Collectors.toList());

                Map<UUID, Integer> latestYearMap =
                    getLatestDataYearByTagsID(locationHierarchy.getIdentifier().toString(), Collections.singletonList(request.getTagId()),
                        getPlanIdentifierFilter(simulation));

                tags = entityTagService.getValuesForTagAndLocationsLatest(
                    request.getTagId(), locationsIds , latestYearMap.get(request.getTagId()));
                if (tags.isEmpty()) {
                    throw new NotFoundException("No tags found for Tag ID: " + request.getTagId());
                }
                tagForDataset = tags.get(0).getTag();
            } else {
                tagForDataset = entityTagService.getEntityTagById(request.getTagId());
            }

            if(!BooleanUtils.isFalse(request.getAddToSimulation())){
                Dataset dataset = createDataset(request, tagForDataset);
                simulation.getDatasets().add(dataset);
                Simulation savedSimulation = simulationRepository.save(simulation);

                Dataset savedDataset = findSavedDataset(savedSimulation, tagForDataset.getIdentifier());

                DataSetYearRangeResponse dataSetYearRange  = getYearRangeByTagId(locationHierarchy.getIdentifier().toString(),
                    request.getTagId().toString(), savedDataset);

                return SimulationDatasetResponse.builder()
                    .simulationId(savedSimulation.getIdentifier())
                    .tagId(request.getTagId())
                    .datasetId(savedDataset.getIdentifier())
                    .datasetName(savedDataset.getName())
                    .datasetType(DatasetType.JSON)
                    .hexColor(savedDataset.getHexColor())
                    .borderColor(savedDataset.getBorderColor())
                    .lineWidth(savedDataset.getLineWidth())
                    .metadata(savedDataset.getMetadata())
                    .locationWithMetadata(returnLocationData ? buildMetadataMap(tags, savedDataset) : Collections.emptyMap())
                    .dataSetYearRange(dataSetYearRange)
                    .build();
            }
            else{

                Dataset tmpDateSet = new Dataset();
                tmpDateSet.setIdentifier(request.getTagId());

                DataSetYearRangeResponse dataSetYearRange  = getYearRangeByTagId(locationHierarchy.getIdentifier().toString(),
                    request.getTagId().toString(), tmpDateSet);

                return SimulationDatasetResponse.builder()
                    .simulationId(simulation.getIdentifier())
                    .tagId(request.getTagId())
                    .datasetId(request.getTagId())
                    .datasetName("custom-" + request.getTagId())
                    .datasetType(DatasetType.JSON)
                    .hexColor(request.getHexColor())
                    .borderColor(request.getBorderColor() != null ? request.getBorderColor() : DEFAULT_BORDER_COLOR)
                    .lineWidth(request.getLineWidth())
                    .metadata(request.getMetadata())
                    .locationWithMetadata(returnLocationData ? buildMetadataMap(tags, tmpDateSet) : Collections.emptyMap())
                    .dataSetYearRange(dataSetYearRange)
                    .build();
            }
        } else if (request.getDatasetType() == DatasetType.RASTER ) {
            if(!BooleanUtils.isFalse(request.getAddToSimulation())){
                MapLayer mapLayer = mapLayerRepository.findByLayerIdentifier(request.getDataSetId())
                    .orElseThrow(() -> new NotFoundException("MapLayer not found with ID: " + request.getDataSetId()));

                RasterDataset rasterDataset = RasterDataset.builder()
                    .mapLayer(mapLayer)
                    .datasetIdentifier(request.getDataSetId())
                    .name(mapLayer.getName())
                    .colorRamp(request.getHexColor())
                    .metadata(request.getMetadata())
                    .build();

                simulation.getRasterDatasets().add(rasterDataset);
                Simulation savedSimulation = simulationRepository.save(simulation);

                RasterDataset savedRasterDataset = (savedSimulation.getRasterDatasets() != null && !savedSimulation.getRasterDatasets().isEmpty())
                        ? savedSimulation.getRasterDatasets().get(savedSimulation.getRasterDatasets().size() - 1)
                        : null;

                if(savedRasterDataset == null) {
                    throw new NotFoundException("Could not retrieve raster dataset for MapLayer ID: " + mapLayer.getId());
                }

                return SimulationDatasetResponse.builder()
                    .simulationId(savedSimulation.getIdentifier())
                    .tagId(request.getTagId())
                    .datasetId(savedRasterDataset.getIdentifier())
                    .datasetName(savedRasterDataset.getName())
                    .datasetType(DatasetType.RASTER)
                    .hexColor(savedRasterDataset.getColorRamp())
                    .borderColor(null)
                    .lineWidth(null)
                    .metadata(savedRasterDataset.getMetadata())
                    .locationWithMetadata(Collections.emptyMap())
                    .dataSetYearRange(null)
                    .build();
            }
            else {
                return SimulationDatasetResponse.builder()
                    .simulationId(simulation.getIdentifier())
                    .tagId(request.getTagId())
                    .datasetId(request.getTagId())
                    .datasetName("custom-" + request.getTagId())
                    .datasetType(DatasetType.RASTER)
                    .hexColor(request.getHexColor())
                    .borderColor(request.getBorderColor() != null ? request.getBorderColor() : DEFAULT_BORDER_COLOR)
                    .lineWidth(request.getLineWidth())
                    .metadata(request.getMetadata())
                    .locationWithMetadata(Collections.emptyMap())
                    .dataSetYearRange(null)
                    .build();
            }
        }
        else {
            throw new IllegalArgumentException("Invalid dataset type");
        }
    }

    private Dataset createDataset(SimulationDatasetRequest request, EntityTag tag) {

        return Dataset.builder()
                .entityTag(tag)
                .hexColor(request.getHexColor())
                .lineWidth(request.getLineWidth())
                .borderColor(request.getBorderColor() != null ? request.getBorderColor() : DEFAULT_BORDER_COLOR)
                .name(tag.getTag())
                .metadata(request.getMetadata())
                .build();
    }

    private Dataset findSavedDataset(Simulation savedSimulation, UUID tagId) {
        return savedSimulation.getDatasets().stream()
                .filter(dataset -> dataset.getEntityTag() != null && dataset.getEntityTag().getIdentifier().equals(tagId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException(
                        "Could not retrieve dataset for Tag ID: " + tagId));
    }

    private Map<String, EntityMetadataResponse> buildMetadataMap(List<AggregateWithTagProjection> tags, Dataset savedDataset) {
        return tags.stream()
                .collect(Collectors.toMap(
                        AggregateWithTagProjection::getLocationIdentifier,
                        tag -> new EntityMetadataResponse(
                                getRequestedValue(tag),
                                tag.getTag().getTag(),
                                tag.getEventType(),
                                savedDataset.getIdentifier()
                        )
                ));
    }

    private SearchSourceBuilder buildLocationWithoutMetadataQuery(List<String> locationIds, UUID hierarchyId, Collection<String> tagsNames) {
        var termsQuery = QueryBuilders.termsQuery("id.keyword", locationIds);
        var existsQuery = QueryBuilders.existsQuery("hierarchyDetailsElastic." + hierarchyId);
        var nestedQuery = QueryBuilders.nestedQuery(
                "hierarchyDetailsElastic",
                existsQuery,
                ScoreMode.None
        );
        BoolQueryBuilder boolQuery = QueryBuilders.boolQuery()
                .must(termsQuery)
                .must(nestedQuery);

        String collect = tagsNames.stream()
                .map(tag -> "n.add('" + tag + "');")
                .collect(Collectors.joining(""));
        Script inline = new Script(ScriptType.INLINE, "painless",
                "List a = params['_source']['metadata']; List n = new ArrayList(); " + collect
                        + "  return a.stream().filter(val->n.contains(val.tag) && val.hierarchyIdentifier.equals('"
                        + hierarchyId + "')).collect(Collectors.toList());",
                new HashMap<>());

        return new SearchSourceBuilder()
                .fetchSource(null, new String[]{"metadata"})
                .query(boolQuery)
                .scriptField("meta", inline)
                .size(10000);
    }

    private List<List<String>> getBatches(List<String> items, int batchSize) {
        List<List<String>> batches = new ArrayList<>();
        for (int i = 0; i < items.size(); i += batchSize) {
            batches.add(items.subList(i, Math.min(i + batchSize, items.size())));
        }
        return batches;
    }

    private List<LocationResponse> executeSearch(SearchSourceBuilder query, UUID hierarchyId) {
        SearchRequest searchRequest = new SearchRequest(elasticIndex);
        searchRequest.source(query);

        try {
            SearchResponse response = client.search(searchRequest, RequestOptions.DEFAULT);
            return Arrays.stream(response.getHits().getHits())
                    .filter(Objects::nonNull).map(hit -> {
                        LocationResponse locationResponse = null;
                        try {
                            locationResponse = LocationResponseFactory.fromSearchHit(hit, null,
                                    hierarchyId.toString());
                        } catch (JsonProcessingException e) {
                            e.printStackTrace();
                        }

                        return locationResponse;
                    }).filter(Objects::nonNull).collect(Collectors.toList());
        } catch (IOException e) {
            throw new RuntimeException("Error executing Elasticsearch query", e);
        }
    }

    private Double getRequestedValue(AggregateWithTagProjection projection) {
        // Split the tag with suffix into name and aggregation type
        String tagName = projection.getTag().getTag();
        String[] parts = tagName.split("-(?=[^-]+$)");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Invalid tag name format: " + tagName);
        }
        String aggregationType = parts[1];

        switch (aggregationType.toLowerCase()) {
            case "max":
                return projection.getMax();
            case "min":
                return projection.getMin();
            case "average":
                return projection.getAvg();
            case "sum":
                return projection.getSum();
            case "median":
                return projection.getMedian();
            default:
                throw new IllegalArgumentException("Unsupported aggregation type: " + aggregationType);
        }
    }

    private Map<String, UUID> buildTagsMap(Simulation simulation, List<UUID> requestedDatasetIds) {
        Set<UUID> requestedIdsSet = new HashSet<>(requestedDatasetIds);
        return simulation.getDatasets()
                .stream()
                .filter(dataset -> dataset.getEntityTag() != null && requestedIdsSet.contains(dataset.getIdentifier()))
                .collect(Collectors.toMap(
                        dataset -> dataset.getEntityTag().getTag(),
                        Dataset::getIdentifier
                ));
    }

    private Map<String, List<EntityMetadataResponse>> fetchMetadata(
            Simulation simulation, List<UUID> requestedDatasetIds, List<String> locationsIds) {

        List<UUID> tagsIds = simulation.getDatasets()
                .stream()
                .filter(dataset -> dataset.getEntityTag() != null && requestedDatasetIds.contains(dataset.getIdentifier()))
                .map(dataset -> dataset.getEntityTag().getIdentifier())
                .collect(Collectors.toList());

        List<AggregateWithTagProjection> tags = entityTagService.getValuesForTagAndLocations(tagsIds, locationsIds);

        return tags.stream().collect(Collectors.groupingBy(
                AggregateWithTagProjection::getLocationIdentifier,
                Collectors.mapping(tag -> new EntityMetadataResponse(
                        getRequestedValue(tag),
                        tag.getTag().getTag(),
                        tag.getEventType(),
                        simulation.getDatasets().stream()
                                .filter(dataset -> dataset.getEntityTag() != null && dataset.getEntityTag().getIdentifier().equals(tag.getTag().getIdentifier()))
                                .findFirst()
                                .get()
                                .getIdentifier()
                ), Collectors.toList())
        ));
    }

    private List<LocationResponse> fetchLocationsWithGeometryES(
        UUID defaultHierarchyId, Map<String, UUID> tagsMap, List<String> locationsIds) {

        SearchRequest searchRequest = new SearchRequest(elasticIndex);
        searchRequest.source(buildLocationWithoutMetadataQuery(locationsIds, defaultHierarchyId, tagsMap.keySet()));

        try {
            SearchResponse searchResponse = client.search(searchRequest, RequestOptions.DEFAULT);
            return Arrays.stream(searchResponse.getHits().getHits())
                .filter(Objects::nonNull).map(hit -> {
                    try {
                        return LocationResponseFactory.fromSearchHit(hit, null,
                            defaultHierarchyId.toString());
                    } catch (JsonProcessingException e) {
                        e.printStackTrace();
                        return null;
                    }
                }).collect(Collectors.toList());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private List<LocationResponse> fetchLocationsWithGeometry(List<String> locationsIds, UUID locationHierarchyId) {
        List<LocationWithAncestryProjection> locations = locationService.getLocationWithAncestryProjection(
            locationsIds.stream().map(UUID::fromString).collect(Collectors.toList()),locationHierarchyId
        );
        return LocationResponseFactory.fromLocationWithAncestryProjectionList(locations);
    }

    private Map<String, List<EntityMetadataResponse>> fetchLocationsMetaData(
        UUID locationHierarchyId, Map<String, UUID> tagsMap, List<String> locationsIds,
        Map<UUID, Integer> dataSetYearFilter, String planIdentifier) {

        Map<Integer, List<UUID>> entityTagIdsByYear = dataSetYearFilter.entrySet()
            .stream()
            .collect(Collectors.groupingBy(
                Map.Entry::getValue, // group by year
                Collectors.mapping(Map.Entry::getKey, Collectors.toList()) // collect UUIDs
            ));

        List<LocationWithMetadataProjection> allResults = new ArrayList<>();
        for (Map.Entry<Integer, List<UUID>> entry : entityTagIdsByYear.entrySet()) {
            Integer year = entry.getKey() == -1 ? 0 : entry.getKey();
            List<UUID> tagIds = entry.getValue();

            List<LocationWithMetadataProjection> results =
                importAggregateByDateRepository.findLocationsWithMetadata(
                    locationsIds,
                    locationHierarchyId.toString(),
                    tagIds.stream().map(UUID::toString).collect(Collectors.toList()),
                    year,
                    planIdentifier
                );
            allResults.addAll(results);
        }

        return LocationResponsesFromProjectionsFactory.buildEntityMetadataResponseMapFromProjectionsWithoutGeom(allResults, tagsMap);
    }


    private List<LocationResponse> setLocationProperties(List<LocationDetailsProjection> locationDetailsProjections) {
        return locationDetailsProjections.stream().map(projection -> {
            LocationResponse locationResponse = new LocationResponse();
            locationResponse.setIdentifier(UUID.fromString(projection.getLocationId()));

            LocationPropertyResponse properties = new LocationPropertyResponse();
            properties.setChildrenNumber(projection.getChildrenCount());
            properties.setParentIdentifier(UUID.fromString(projection.getParentLocationId()));
            properties.setId(projection.getLocationId());
            properties.setGeographicLevel(projection.getGeographicLevelName());
            properties.setAssigned(projection.getAssigned());
            locationResponse.setProperties(properties);

            List<String> ancestry = projection.getAncestry();
            locationResponse.setAncestry(ancestry == null || ancestry.isEmpty() || ancestry.get(0) == null || ancestry.get(0).isBlank()
                    ? Collections.emptyList()
                    : Arrays.stream(ancestry.get(0).split(",")).collect(Collectors.toList()));

            return locationResponse;
        }).collect(Collectors.toList());
    }

    private void applyPlanAssignments(List<LocationResponse> locations, Simulation simulation) {
        List<PlanAssignment> planAssignments = planAssignmentService.getPlanAssignmentsByPlanIdentifier(simulation.getPlan().getIdentifier());
        Map<UUID, List<PlanAssignment>> planAssignmentMap = planAssignments.stream()
                .collect(Collectors.groupingBy(
                        planAssignment -> planAssignment.getPlanLocations().getLocation().getIdentifier()));

        // Selected assignments by their location: a team selected on an ancestor covers the location
        Map<UUID, List<PlanAssignment>> selectedByLocation = planAssignments.stream()
                .filter(PlanAssignment::isSelected)
                .collect(Collectors.groupingBy(
                        planAssignment -> planAssignment.getPlanLocations().getLocation().getIdentifier()));
        Map<UUID, List<UUID>> ancestryByLocation = selectedByLocation.isEmpty() || locations.isEmpty()
                ? Collections.emptyMap()
                : locationRelationshipRepository.findAllByLocationIds(
                        locations.stream().map(LocationResponse::getIdentifier).collect(Collectors.toList()),
                        simulation.getPlan().getLocationHierarchy().getIdentifier()).stream()
                .filter(relationship -> relationship.getAncestry() != null)
                .collect(Collectors.toMap(relationship -> relationship.getLocation().getIdentifier(),
                        LocationRelationship::getAncestry, (first, second) -> first));

        locations.forEach(loc -> {
            List<PlanAssignment> assignments = planAssignmentMap.get(loc.getIdentifier());
            List<OrganizationResponse> teams = (assignments != null)
                    ? assignments.stream()
                    .map(el -> {
                        OrganizationResponse team = OrganizationResponseFactory.fromEntityIdAndName(el.getOrganization());
                        team.setSelected(el.isSelected());
                        return team;
                    })
                    .collect(Collectors.toList())
                    : Collections.emptyList();
            loc.setTeams(teams);
            loc.setInheritedTeams(inheritedTeams(loc.getIdentifier(),
                    ancestryByLocation.getOrDefault(loc.getIdentifier(), Collections.emptyList()), selectedByLocation));
        });
    }

    // Teams selected on an ancestor, one entry per team; a team also selected on the location itself is not repeated
    private List<InheritedTeamResponse> inheritedTeams(UUID locationIdentifier, List<UUID> ancestry,
            Map<UUID, List<PlanAssignment>> selectedByLocation) {
        Set<UUID> selectedHere = selectedByLocation.getOrDefault(locationIdentifier, Collections.emptyList()).stream()
                .map(planAssignment -> planAssignment.getOrganization().getIdentifier())
                .collect(Collectors.toSet());
        Map<UUID, InheritedTeamResponse> inherited = new LinkedHashMap<>();
        for (UUID ancestorIdentifier : ancestry) {
            for (PlanAssignment planAssignment : selectedByLocation.getOrDefault(ancestorIdentifier, Collections.emptyList())) {
                UUID teamIdentifier = planAssignment.getOrganization().getIdentifier();
                if (selectedHere.contains(teamIdentifier)) {
                    continue;
                }
                inherited.putIfAbsent(teamIdentifier, InheritedTeamResponse.builder()
                        .identifier(teamIdentifier)
                        .name(planAssignment.getOrganization().getName())
                        .viaLocationIdentifier(ancestorIdentifier)
                        .viaLocationName(planAssignment.getPlanLocations().getLocation().getName())
                        .build());
            }
        }
        return new ArrayList<>(inherited.values());
    }

    private void applyBusinessStatus(List<LocationResponse> locations, UUID defaultHierarchyId, Simulation simulation) {
        locations.forEach(loc -> {
            if (Objects.equals(loc.getProperties().getGeographicLevel(), "structure")) {
                String taskStatus = locationBusinessStatusService.findLocationBusinessState(defaultHierarchyId,
                        loc.getIdentifier(), simulation.getPlan().getIdentifier());
                if (taskStatus != null) {
                    loc.getProperties().setBusinessStatus(taskStatus);
                }
            }
        });
    }

    private void applyMetadataAndPopulationData(List<LocationResponse> locations, Map<String, List<EntityMetadataResponse>> metadataMap, List<LocationDetailsProjection> projections) {
        locations.forEach(loc -> {
            String locationId = loc.getIdentifier().toString();
            loc.getProperties().setMetadata(metadataMap.getOrDefault(locationId, new ArrayList<>()));

            if (loc.getProperties().getPopulation() == null) {
                try {
                    Optional<LocationDetailsProjection> projection = projections.stream().filter(p -> p.getLocationId().equals(loc.getIdentifier().toString())).findFirst();
                    if (projection.isPresent() && projection.get().getPopulationData() != null) {
                        loc.getProperties().setPopulation(objectMapper.readValue(projection.get().getPopulationData(), PopulationResponseData.class));
                    }
                } catch (JsonProcessingException e) {
                    loc.getProperties().setPopulation(null);
                }
            }
        });
    }

    private void applyPopulationData(List<LocationResponse> locations, List<LocationDetailsProjection> projections) {
        locations.forEach(loc -> {
            String locationId = loc.getIdentifier().toString();

            if (loc.getProperties().getPopulation() == null) {
                try {
                    Optional<LocationDetailsProjection> projection = projections.stream().filter(p -> p.getLocationId().equals(loc.getIdentifier().toString())).findFirst();
                    if (projection.isPresent() && projection.get().getPopulationData() != null) {
                        loc.getProperties().setPopulation(objectMapper.readValue(projection.get().getPopulationData(), PopulationResponseData.class));
                    }
                } catch (JsonProcessingException e) {
                    loc.getProperties().setPopulation(null);
                }
            }
        });
    }

    private void applyStructureCounts(List<LocationResponse> locations, UUID defaultHierarchyId) {
        locations.forEach(loc -> {
            try {
                loc.getProperties().setNumberOfStructures(countMatchingLocations(defaultHierarchyId, loc.getIdentifier()));
            } catch (IOException e) {
                loc.getProperties().setNumberOfStructures(0L);
            }
        });
    }

    public long countMatchingLocations(UUID hierarchyId, UUID parentLocationId) throws IOException {
        SearchRequest searchRequest = new SearchRequest(elasticIndex);
        SearchSourceBuilder sourceBuilder = new SearchSourceBuilder();
        sourceBuilder.size(0);
        sourceBuilder.trackTotalHits(true);
        TermQueryBuilder levelQuery = QueryBuilders.termQuery("level", "structure");

        String dynamicField = "hierarchyDetailsElastic." + hierarchyId.toString() + ".ancestry.keyword";
        TermQueryBuilder nestedTermQuery = QueryBuilders.termQuery(dynamicField, parentLocationId.toString());

        NestedQueryBuilder nestedQuery = QueryBuilders.nestedQuery("hierarchyDetailsElastic", nestedTermQuery, ScoreMode.Avg);

        BoolQueryBuilder boolQuery = QueryBuilders.boolQuery()
                .must(levelQuery)
                .must(nestedQuery);

        sourceBuilder.query(boolQuery);

        searchRequest.source(sourceBuilder);

        SearchResponse searchResponse = client.search(searchRequest, RequestOptions.DEFAULT);

        return Objects.requireNonNull(searchResponse.getHits().getTotalHits()).value;
    }

    public List<LocationResponse> getStructuresWithinBoundingBox(double topLeftLon, double topLeftLat, double bottomRightLon, double bottomRightLat) {
//        UUID defaultHierarchyId = locationHierarchyService.getDefaultHierarchy().getIdentifier();
        List<LocationResponse> structures = new ArrayList<>();

//        LocationHierarchy locationHierarchy = simulation.getPlan().getLocationHierarchy();

        UUID locationHierarchyIdentifier = UUID.randomUUID();

        try {
            EnvelopeBuilder envelopeBuilder = new EnvelopeBuilder(
                    new Coordinate(topLeftLon, topLeftLat),
                    new Coordinate(bottomRightLon, bottomRightLat)
            );

            GeoShapeQueryBuilder geoShapeQuery = QueryBuilders
                    .geoShapeQuery("geometry", envelopeBuilder)
                    .relation(ShapeRelation.INTERSECTS);

            BoolQueryBuilder boolQuery = QueryBuilders.boolQuery()
                    .filter(QueryBuilders.termQuery("level", "structure"))
                    .filter(geoShapeQuery);

            SearchSourceBuilder sourceBuilder = new SearchSourceBuilder()
                    .query(boolQuery)
                    .size(1000);

            SearchRequest searchRequest = new SearchRequest(elasticIndex);
            searchRequest.source(sourceBuilder);

            SearchResponse searchResponse = client.search(searchRequest, RequestOptions.DEFAULT);

            for (SearchHit hit : searchResponse.getHits().getHits()) {
                structures.add(LocationResponseFactory.fromSearchHit(hit, null, locationHierarchyIdentifier.toString()));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        return structures;
    }


    /**
     * Value of the planidentifier filter on aggregated tag values: rows with no plan identifier
     * (dataset imports) are always included, plus the 'user-set' rows of the simulation plan's
     * instance. A plan without an instance only sees the rows with no plan identifier.
     */
    private String getPlanIdentifierFilter(Simulation simulation) {
        Instance instance = simulation.getPlan() != null ? simulation.getPlan().getInstance() : null;
        return instance != null ? instance.getIdentifier().toString() : "";
    }

    private Map<UUID,Integer> getLatestDataYearByTagsID(String hierarchyId, List<UUID> tagIds, String planIdentifier){
        List<TagYearAggregateDateProjection> latestYears =
            importAggregateByDateRepository.findLatestYearPerTag(hierarchyId,  tagIds.stream().map(UUID::toString).collect(Collectors.toList()),
                planIdentifier);

        Map<UUID, Integer> resultMap = latestYears.stream()
            .collect(Collectors.toMap(
                p -> UUID.fromString(p.getTagIdentifier()),
                p -> p.getYear() != null ? p.getYear() : 0,
                (existing, replacement) -> existing
            ));

        Map<UUID, Integer> tagYearMap = new HashMap<>();

        for (UUID tagId : tagIds) {
            tagYearMap.put(tagId, resultMap.getOrDefault(tagId, 0));
        }

        return tagYearMap;
    }

    private Map<String,Integer> getLatestDataYearByTagName(String hierarchyId, List<UUID> tagIds, String planIdentifier){
        List<TagYearAggregateDateProjection> latestYears =
            importAggregateByDateRepository.findLatestYearPerTag(hierarchyId,  tagIds.stream().map(UUID::toString).collect(Collectors.toList()),
                planIdentifier);

        Map<UUID, TagYearAggregateDateProjection> resultMap = latestYears.stream()
            .collect(Collectors.toMap(
                p -> UUID.fromString(p.getTagIdentifier()) ,
                p -> p,
                (existing, replacement) -> existing
            ));

        Map<String, Integer> tagYearMap = new HashMap<>();

        for (UUID tagId : tagIds) {
            TagYearAggregateDateProjection projection = resultMap.get(tagId);
            Integer year = (projection != null && projection.getYear() != null)
                ? projection.getYear()
                : 0;

            tagYearMap.put(tagId.toString(), year);
        }

        return tagYearMap;
    }
}