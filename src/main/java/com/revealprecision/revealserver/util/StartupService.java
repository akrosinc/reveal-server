package com.revealprecision.revealserver.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.revealprecision.revealserver.api.v1.dto.response.PopulationResponse;
import com.revealprecision.revealserver.api.v1.dto.response.PopulationResponseData;
import com.revealprecision.revealserver.client.PopulationClient;
import com.revealprecision.revealserver.exceptions.NotFoundException;
import com.revealprecision.revealserver.persistence.domain.Location;
import com.revealprecision.revealserver.persistence.repository.LocationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.util.Pair;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class StartupService {

    private final PopulationClient populationClient;
    private final LocationRepository locationRepository;
    private final ObjectMapper objectMapper;

    @Value("${webClient.population.populateAtStartUp:true}")
    private boolean populateAtStartUp;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!populateAtStartUp) {
            log.info("Population data load at startup is disabled (webClient.population.populateAtStartUp=false)");
            return;
        }
        if (!populationDataLoaded())
            fetchAndProcessPopulationData();
    }

    public boolean populationDataLoaded() {
        return locationRepository.populationDataExistsForAll();
    }

    public void fetchAndProcessPopulationData() {
        Set<UUID> locationsIds = locationRepository.findAllIdentifiersWithoutPopulationData();
        log.info("Fetching population data for {} locations without population data", locationsIds.size());
        Flux.fromIterable(locationsIds)
            .delayElements(Duration.ofMillis(333))
            .flatMap(id -> Mono.defer(() -> getPopulationDataForLocation(id)
                        .retryWhen(Retry.backoff(3, Duration.ofSeconds(2))
                            .filter(throwable -> throwable instanceof WebClientResponseException
                                && ((WebClientResponseException) throwable).getStatusCode().is5xxServerError())))
                    .subscribeOn(Schedulers.boundedElastic())
                    .onErrorResume(e -> {
                        log.error("Failed to load population data for location {}: {}", id, e.toString());
                        return Mono.empty();
                    }),
                5)
            .subscribe();
    }

    public Mono<PopulationResponseData> getPopulationDataForLocation(UUID locationId) {
        Location location = locationRepository.findById(locationId).orElseThrow(
            () -> new NotFoundException(Pair.of(Location.Fields.identifier, locationId),
                Location.class));
        var geoJson = JtsGeometryUtil.toGeoJson(location.getGeometry());
        List<Object> coordinates = geoJson.getCoordinates();
        var coordinatesWithElevation = addElevation(coordinates);
        Mono<PopulationResponse> response = populationClient.getPopulationForLocation(geoJson.getType(), coordinatesWithElevation);
        return response
            .publishOn(Schedulers.boundedElastic())
            .flatMap(res -> {
                if (res.getResults() != null && !res.getResults().isEmpty()
                    && res.getResults().get(0).getPopulationData() != null) {
                    var population = res.getResults().get(0).getPopulationData();
                    JsonNode jsonNode = objectMapper.valueToTree(population);
                    locationRepository.updatePopulationData(locationId, jsonNode);
                    return Mono.just(population);
                }
                return Mono.empty();
            });
    }

    @SuppressWarnings("unchecked")
    private List<Object> addElevation(List<Object> coordinates) {
        List<Object> result = new ArrayList<>(coordinates.size());

        for (Object item : coordinates) {
            if (item instanceof List) {
                List<Object> nestedList = (List<Object>) item;
                if (!nestedList.isEmpty() && nestedList.get(0) instanceof Number) {
                    List<Double> updatedPoint = new ArrayList<>(3);
                    for (Object value : nestedList) {
                        if (value instanceof Number) {
                            updatedPoint.add(((Number) value).doubleValue());
                        } else {
                            throw new IllegalArgumentException("Unexpected value in coordinate list: " + value);
                        }
                    }
                    if (updatedPoint.size() == 2) {
                        updatedPoint.add(0.0);
                    }
                    result.add(updatedPoint);
                } else {
                    result.add(addElevation(nestedList));
                }
            } else {
                throw new IllegalArgumentException("Unexpected non-list item in coordinates: " + item);
            }
        }

        return result;
    }

}