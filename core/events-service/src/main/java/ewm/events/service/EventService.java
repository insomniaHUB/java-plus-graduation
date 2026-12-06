package ewm.events.service;

import client.StatsClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dto.*;
import dto.EventShortDto;
import ewm.client.CategoryClient;
import ewm.client.RequestClient;
import ewm.client.UserClient;
import ru.practicum.dto.EndpointHitDto;
import ru.practicum.dto.ViewStatsDto;
import ewm.events.dto.*;
import ewm.events.dto.params.AdminEventParams;
import ewm.events.dto.params.PaginationParams;
import ewm.events.dto.params.PublicEventParams;
import ewm.events.dto.params.UserEventPathParams;
import ewm.events.mapper.EventMapper;
import ewm.events.model.Event;
import enums.State;
import ewm.events.repository.EventsRepository;
import ewm.events.repository.specification.EventSpecification;
import exception.ConflictException;
import exception.NotFoundException;
import exception.ValidationException;
import feign.FeignException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class EventService {

    private final EventsRepository eventsRepository;
    private final EventMapper eventMapper;
    private final StatsClient statsClient;
    private final ObjectMapper objectMapper;

    private final UserClient userClient;
    private final CategoryClient categoryClient;
    private final RequestClient requestClient;

    private static final String DATE_FORMAT = "yyyy-MM-dd HH:mm:ss";
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern(DATE_FORMAT);
    private static final String APP_NAME = "ewm-main-service";

    @Transactional(readOnly = true)
    public List<EventShortDto> getEvents(PublicEventParams params, HttpServletRequest request) {
        LocalDateTime startDate = params.getRangeStart();
        LocalDateTime endDate = params.getRangeEnd();

        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            throw new ValidationException("rangeStart must be before rangeEnd");
        }

        sendHitToStats("/events", request.getRemoteAddr());

        Specification<Event> spec = Specification
                .where(EventSpecification.published())
                .and(EventSpecification.hasText(params.getText()))
                .and(EventSpecification.hasCategories(params.getCategories()))
                .and(EventSpecification.hasPaid(params.getPaid()))
                .and(EventSpecification.dateAfter(startDate))
                .and(EventSpecification.dateBefore(endDate));

        return switch (params.getSort()) {
            case VIEWS -> getEventsSortedByViews(spec, params);
            case EVENT_DATE -> getEventsSortedByDate(spec, params);
            case null -> getEventsSortedByDate(spec, params);
        };
    }

    @Transactional(readOnly = true)
    public List<EventFullDto> getAdminEvents(AdminEventParams params) {
        LocalDateTime startDate = params.getRangeStart();
        LocalDateTime endDate = params.getRangeEnd();

        PageRequest pageRequest = PageRequest.of(
                params.getFrom() / params.getSize(),
                params.getSize(),
                Sort.by(Sort.Direction.DESC, "eventDate")
        );

        List<State> states = params.getStates() == null
                ? null
                : params.getStates().stream()
                .map(State::valueOf)
                .toList();

        Specification<Event> spec = Specification
                .where(EventSpecification.hasUser(params.getUsers()))
                .and(EventSpecification.hasStates(states)
                        .and(EventSpecification.hasCategories(params.getCategories()))
                        .and(EventSpecification.dateAfter(startDate))
                        .and(EventSpecification.dateBefore(endDate)));

        Page<Event> page = eventsRepository.findAll(spec, pageRequest);
        List<Event> events = page.getContent();

        if (events.isEmpty()) {
            return Collections.emptyList();
        }

        return events.stream()
                .map(this::toEnrichedFullDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public EventFullDto getEvent(Long id, HttpServletRequest request) {
        Event event = eventsRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Event с id=" + id + " не найден"));

        if (event.getState() != State.PUBLISHED) {
            throw new NotFoundException("Event с id=" + id + " не найден");
        }

        sendHitToStats("/events/" + id, request.getRemoteAddr());

        return toEnrichedFullDto(event);
    }

    public EventFullDto createEvent(Long userId, NewEventDto dto) {
        UserShortDto user = getUserOrThrow(userId);
        CategoryDto category = getCategoryOrThrow(dto.getCategory());

        Event event = eventMapper.toEvent(dto, category, user);

        event.setCreatedOn(LocalDateTime.now());
        event.setState(State.PENDING);

        event = eventsRepository.save(event);

        EventFullDto result = eventMapper.toEventFullDto(event);

        result.setCategory(category);
        result.setInitiator(user);

        result.setViews(0L);
        result.setConfirmedRequests(0L);

        return result;
    }

    @Transactional(readOnly = true)
    public EventFullDto getUserEvent(UserEventPathParams params) {
        Event event = eventsRepository.findByIdAndInitiatorId(
                        params.getEventId(), params.getUserId())
                .orElseThrow(() -> new NotFoundException(
                        "Event с id=" + params.getEventId() + " не найден"));

        return toEnrichedFullDto(event);
    }

    @Transactional(readOnly = true)
    public List<EventShortDto> getUserEvents(Long userId, PaginationParams params, HttpServletRequest request) {
        getUserOrThrow(userId);

        sendHitToStats("/users/" + userId + "/events", request.getRemoteAddr());

        PageRequest pageRequest = PageRequest.of(
                params.getFrom() / params.getSize(),
                params.getSize(),
                Sort.by(Sort.Direction.DESC, "eventDate"));
        Page<Event> page = eventsRepository.findByInitiatorId(userId, pageRequest);
        List<Event> events = page.getContent();

        if (events.isEmpty()) {
            return Collections.emptyList();
        }

        return events.stream()
                .map(this::toEnrichedShortDto)
                .toList();
    }

    public EventFullDto updateAdminEvent(Long eventId, UpdateEventAdminRequest request) {
        Event event = eventsRepository.findById(eventId)
                .orElseThrow(() -> new NotFoundException(
                        "Event с id=" + eventId + " не найден"));

        updateAdminEventFields(event, request);
        handleAdminStateAction(event, request.getStateAction());

        event = eventsRepository.save(event);

        return toEnrichedFullDto(event);
    }

    public EventFullDto updateUserEvent(UserEventPathParams params, UpdateEventUserRequest dto) {
        Event event = eventsRepository.findByIdAndInitiatorId(params.getEventId(), params.getUserId())
                .orElseThrow(() -> new NotFoundException("Event с id=" + params.getEventId() + " не найден"));

        if (event.getState() == State.PUBLISHED) {
            throw new ConflictException("Можно изменять только отмененные события или события в состоянии ожидания модерации");
        }

        if (dto.getAnnotation() != null) event.setAnnotation(dto.getAnnotation());
        if (dto.getDescription() != null) event.setDescription(dto.getDescription());
        if (dto.getTitle() != null) event.setTitle(dto.getTitle());
        if (dto.getPaid() != null) event.setPaid(dto.getPaid());
        if (dto.getParticipantLimit() != null) event.setParticipantLimit(dto.getParticipantLimit());
        if (dto.getRequestModeration() != null) event.setRequestModeration(dto.getRequestModeration());

        if (dto.getCategory() != null) {
            getCategoryOrThrow(dto.getCategory());
            event.setCategoryId(dto.getCategory()); // храним ID, а не объект
        }

        if (dto.getStateAction() != null) {
            switch (dto.getStateAction()) {
                case SEND_TO_REVIEW -> event.setState(State.PENDING);
                case CANCEL_REVIEW -> event.setState(State.CANCELED);
                default -> throw new ValidationException("Неизвестное состояние: " + dto.getStateAction());
            }
        }

        event = eventsRepository.save(event);

        return toEnrichedFullDto(event);
    }

    private EventFullDto toEnrichedFullDto(Event event) {
        EventFullDto dto = eventMapper.toEventFullDto(event);

        dto.setCategory(categoryClient.getCategoryById(event.getCategoryId()));
        dto.setInitiator(userClient.getUserById(event.getInitiatorId()));

        enrichEventWithStats(dto);

        return dto;
    }

    private EventShortDto toEnrichedShortDto(Event event) {
        EventShortDto dto = eventMapper.toEventShortDto(event);

        dto.setCategory(categoryClient.getCategoryById(event.getCategoryId()));
        dto.setInitiator(userClient.getUserById(event.getInitiatorId()));

        enrichEventsWithStats(List.of(dto));

        return dto;
    }

    private Map<Long, Long> getViewsMap(List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Collections.emptyMap();
        }

        List<String> uris = eventIds.stream()
                .map(id -> "/events/" + id)
                .toList();

        ResponseEntity<Object> response = statsClient.get(
                LocalDateTime.of(2000, 1, 1, 0, 0),
                LocalDateTime.now(),
                uris,
                true
        );

        if (response.getBody() == null) {
            return Collections.emptyMap();
        }

        List<ViewStatsDto> stats = objectMapper.convertValue(
                response.getBody(),
                new TypeReference<List<ViewStatsDto>>() {}
        );

        if (stats == null || stats.isEmpty()) {
            return Collections.emptyMap();
        }

        return stats.stream()
                .collect(Collectors.toMap(
                        stat -> Long.parseLong(
                                stat.uri().substring(stat.uri().lastIndexOf('/') + 1)
                        ),
                        ViewStatsDto::hits,
                        (existing, replacement) -> existing
                ));
    }

    private Map<Long, Long> getConfirmedRequestsMap(List<Long> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) {
            return Collections.emptyMap();
        }

        try {
            Map<Long, Long> counts =
                    requestClient.getConfirmedRequestsCount(eventIds);

            return counts != null ? counts : Collections.emptyMap();
        } catch (FeignException e) {
            log.warn("Не удалось получить количество заявок: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    private void enrichEventWithStats(EventFullDto dto) {
        Map<Long, Long> viewsMap = getViewsMap(List.of(dto.getId()));
        Map<Long, Long> confirmedMap = getConfirmedRequestsMap(List.of(dto.getId()));

        dto.setViews(viewsMap.getOrDefault(dto.getId(), 0L));
        dto.setConfirmedRequests(confirmedMap.getOrDefault(dto.getId(), 0L));
    }

    private void enrichEventsWithStats(List<EventShortDto> dtos) {
        if (dtos.isEmpty()) {
            return;
        }

        List<Long> eventIds = dtos.stream()
                .map(EventShortDto::getId)
                .toList();

        Map<Long, Long> viewsMap = getViewsMap(eventIds);
        Map<Long, Long> confirmedMap = getConfirmedRequestsMap(eventIds);

        dtos.forEach(dto -> {
            dto.setViews(viewsMap.getOrDefault(dto.getId(), 0L));
            dto.setConfirmedRequests(confirmedMap.getOrDefault(dto.getId(), 0L));
        });
    }

    private void enrichEventFullDtosWithStats(List<EventFullDto> dtos) {
        if (dtos.isEmpty()) {
            return;
        }

        List<Long> eventIds = dtos.stream()
                .map(EventFullDto::getId)
                .toList();

        Map<Long, Long> viewsMap = getViewsMap(eventIds);
        Map<Long, Long> confirmedMap = getConfirmedRequestsMap(eventIds);

        dtos.forEach(dto -> {
            dto.setViews(viewsMap.getOrDefault(dto.getId(), 0L));
            dto.setConfirmedRequests(confirmedMap.getOrDefault(dto.getId(), 0L));
        });
    }

    private LocalDateTime parseAndValidateEventDate(String dateStr, String errorMessage) {
        LocalDateTime eventDate;
        try {
            eventDate = LocalDateTime.parse(dateStr, FORMATTER);
        } catch (Exception e) {
            throw new ValidationException("Неверный формат даты. Ожидается формат: " + DATE_FORMAT);
        }

        if (eventDate.isBefore(LocalDateTime.now().plusHours(2))) {
            throw new ValidationException(errorMessage);
        }

        return eventDate;
    }

    private UserShortDto getUserOrThrow(Long userId) {
        try {
            return userClient.getUserById(userId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("User с id=" + userId + " не найден");
        }
    }

    private CategoryDto getCategoryOrThrow(Long categoryId) {
        try {
            return categoryClient.getCategoryById(categoryId);
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Category с id=" + categoryId + " не найдена");
        }
    }

    private void updateAdminEventFields(Event event, UpdateEventAdminRequest request) {
        if (request.getEventDate() != null) {
            LocalDateTime eventDate;
            try {
                eventDate = LocalDateTime.parse(request.getEventDate(), FORMATTER);
            } catch (Exception e) {
                throw new ValidationException("Неверный формат даты. Ожидается формат: " + DATE_FORMAT);
            }

            if (event.getState() == State.PUBLISHED && eventDate.isBefore(event.getPublishedOn().plusHours(1))) {
                throw new ConflictException("Дата начала изменяемого события должна быть не ранее чем за час от даты публикации");
            }

            if (eventDate.isBefore(LocalDateTime.now())) {
                throw new ValidationException("Дата события не может быть в прошлом");
            }

            event.setEventDate(eventDate);
        }

        if (request.getAnnotation() != null) event.setAnnotation(request.getAnnotation());
        if (request.getDescription() != null) event.setDescription(request.getDescription());
        if (request.getTitle() != null) event.setTitle(request.getTitle());
        if (request.getPaid() != null) event.setPaid(request.getPaid());
        if (request.getParticipantLimit() != null) event.setParticipantLimit(request.getParticipantLimit());
        if (request.getRequestModeration() != null) event.setRequestModeration(request.getRequestModeration());

        if (request.getCategory() != null) {
            getCategoryOrThrow(request.getCategory());
            event.setCategoryId(request.getCategory());
        }
    }

    private void handleAdminStateAction(Event event, StateAction stateAction) {
        if (stateAction == null) {
            return;
        }

        switch (stateAction) {
            case PUBLISH_EVENT -> {
                if (event.getState() != State.PENDING) {
                    throw new ConflictException("Событие должно находиться в состоянии ожидания публикации");
                }
                event.setState(State.PUBLISHED);
                event.setPublishedOn(LocalDateTime.now());
            }
            case REJECT_EVENT -> {
                if (event.getState() == State.PUBLISHED) {
                    throw new ConflictException("Нельзя отклонить опубликованное событие");
                }
                event.setState(State.CANCELED);
            }
            default -> throw new ValidationException("Неизвестное состояние: " + stateAction);
        }
    }

    private List<EventShortDto> getEventsSortedByDate(
            Specification<Event> spec,
            PublicEventParams params
    ) {
        if (Boolean.TRUE.equals(params.getOnlyAvailable())) {
            List<Event> availableEvents = new ArrayList<>(
                    filterAvailableEvents(eventsRepository.findAll(spec))
            );

            availableEvents.sort(Comparator.comparing(Event::getEventDate));

            int from = params.getFrom();

            if (from >= availableEvents.size()) {
                return Collections.emptyList();
            }

            int toIndex = Math.min(from + params.getSize(), availableEvents.size());

            return availableEvents.subList(from, toIndex).stream()
                    .map(this::toEnrichedShortDto)
                    .toList();
        }

        PageRequest pageRequest = PageRequest.of(
                params.getFrom() / params.getSize(),
                params.getSize(),
                Sort.by(Sort.Direction.ASC, "eventDate")
        );

        List<Event> events = eventsRepository.findAll(spec, pageRequest).getContent();

        if (events.isEmpty()) {
            return Collections.emptyList();
        }

        return events.stream()
                .map(this::toEnrichedShortDto)
                .toList();
    }

    private List<EventShortDto> getEventsSortedByViews(Specification<Event> spec, PublicEventParams params) {
        List<Event> allEvents = eventsRepository.findAll(spec);

        if (allEvents.isEmpty()) {
            return Collections.emptyList();
        }

        if (Boolean.TRUE.equals(params.getOnlyAvailable())) {
            allEvents = filterAvailableEvents(allEvents);
        }

        List<EventShortDto> dtos = allEvents.stream()
                .map(this::toEnrichedShortDto)
                .collect(Collectors.toList());

        dtos.sort(Comparator.comparing(EventShortDto::getViews).reversed());;

        int from = params.getFrom();
        int size = params.getSize();

        if (from >= dtos.size()) {
            return Collections.emptyList();
        }

        int toIndex = Math.min(from + size, dtos.size());
        return dtos.subList(from, toIndex);
    }

    private void sendHitToStats(String uri, String ip) {
        statsClient.save(EndpointHitDto.builder()
                .app(APP_NAME)
                .uri(uri)
                .ip(ip)
                .timestamp(LocalDateTime.now())
                .build());
    }

    private void validateCoordinates(Float lat, Float lon) {
        if (lat == null || lon == null) {
            throw new ValidationException("Координаты lat и lon обязательны");
        }

        if (!Float.isFinite(lat) || lat < -90 || lat > 90) {
            throw new ValidationException("Широта должна быть от -90 до 90");
        }

        if (!Float.isFinite(lon) || lon < -180 || lon > 180) {
            throw new ValidationException("Долгота должна быть от -180 до 180");
        }
    }

    @Transactional(readOnly = true)
    public EventShortDto getInternalEvent(Long eventId) {
        return getInternalEvents(List.of(eventId)).get(0);
    }

    @Transactional(readOnly = true)
    public List<EventShortDto> getInternalEvents(List<Long> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) {
            return List.of();
        }

        List<Long> uniqueIds = eventIds.stream()
                .distinct()
                .toList();

        List<Event> events = eventsRepository.findAllById(uniqueIds);

        Map<Long, Event> eventsById = events.stream()
                .collect(Collectors.toMap(
                        Event::getId,
                        event -> event
                ));

        if (!eventsById.keySet().containsAll(uniqueIds)) {
            throw new NotFoundException(
                    "Одно или несколько событий не найдены"
            );
        }

        List<Long> categoryIds = events.stream()
                .map(Event::getCategoryId)
                .distinct()
                .toList();

        List<Long> userIds = events.stream()
                .map(Event::getInitiatorId)
                .distinct()
                .toList();

        Map<Long, CategoryDto> categoriesById =
                categoryClient.getCategoriesByIds(categoryIds)
                        .stream()
                        .collect(Collectors.toMap(
                                CategoryDto::getId,
                                category -> category
                        ));

        Map<Long, UserShortDto> usersById =
                userClient.getUsersByIds(userIds)
                        .stream()
                        .collect(Collectors.toMap(
                                UserShortDto::getId,
                                user -> user
                        ));

        List<EventShortDto> result = uniqueIds.stream()
                .map(eventsById::get)
                .map(event -> {
                    EventShortDto dto = eventMapper.toEventShortDto(event);

                    CategoryDto category = categoriesById.get(event.getCategoryId());
                    UserShortDto initiator = usersById.get(event.getInitiatorId());

                    if (category == null || initiator == null) {
                        throw new NotFoundException(
                                "Не удалось получить категорию или инициатора события"
                        );
                    }

                    dto.setCategory(category);
                    dto.setInitiator(initiator);

                    return dto;
                })
                .toList();

        return result;
    }

    private List<Event> filterAvailableEvents(List<Event> events) {
        if (events.isEmpty()) {
            return List.of();
        }

        List<Long> eventIds = events.stream()
                .map(Event::getId)
                .toList();

        Map<Long, Long> confirmedRequests = getConfirmedRequestsMap(eventIds);

        return events.stream()
                .filter(event -> event.getParticipantLimit() == 0
                        || confirmedRequests.getOrDefault(event.getId(), 0L)
                        < event.getParticipantLimit())
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean hasEventsByCategory(Long categoryId) {
        return eventsRepository.existsByCategoryId(categoryId);
    }
}