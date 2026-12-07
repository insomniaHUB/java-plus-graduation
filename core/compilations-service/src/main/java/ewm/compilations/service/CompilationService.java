package ewm.compilations.service;

import dto.EventShortDto;
import ewm.client.EventsClient;
import ewm.compilations.mapper.CompilationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import common.OffsetPageRequest;
import ewm.compilations.dto.CompilationDto;
import ewm.compilations.dto.NewCompilationDto;
import ewm.compilations.dto.UpdateCompilationRequest;
import ewm.compilations.model.Compilation;
import ewm.compilations.repository.CompilationRepository;
import exception.NotFoundException;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CompilationService {
    private final CompilationRepository compilationRepository;
    private final EventsClient eventsClient;
    private final CompilationMapper compilationMapper;

    @Transactional
    public CompilationDto create(NewCompilationDto newCompilationDto) {
        Compilation compilation = compilationMapper.toCompilationFromNewDto(newCompilationDto);

        List<Long> eventIds = newCompilationDto.getEvents();

        List<EventShortDto> events = loadEvents(eventIds);

        compilation.setEventIds(eventIds == null
                ? new HashSet<>()
                : new HashSet<>(eventIds));

        Compilation saved = compilationRepository.save(compilation);

        CompilationDto result = compilationMapper.toCompilationDto(saved);
        result.setEvents(events);

        return result;
    }

    @Transactional
    public CompilationDto update(Long compId, UpdateCompilationRequest updateCompilationRequest) {
        List<EventShortDto> events;

        Compilation compilation = compilationRepository.findById(compId)
                .orElseThrow(() ->
                        new NotFoundException(
                                "Compilation with id=" + compId + " was not found"));

        if (updateCompilationRequest.getTitle() != null) {
            compilation.setTitle(updateCompilationRequest.getTitle());
        }

        if (updateCompilationRequest.getPinned() != null) {
            compilation.setPinned(updateCompilationRequest.getPinned());
        }

        if (updateCompilationRequest.getEvents() != null) {
            List<Long> eventIds = updateCompilationRequest.getEvents();

            events = loadEvents(eventIds);

            compilation.setEventIds(new HashSet<>(eventIds));
        } else {
            events = loadEvents(
                    new ArrayList<>(compilation.getEventIds())
            );
        }

        Compilation saved = compilationRepository.save(compilation);

        CompilationDto result = compilationMapper.toCompilationDto(saved);
        result.setEvents(events);

        return result;
    }

    @Transactional
    public void delete(Long id) {
        Compilation compilation = compilationRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Подборка не найдена"));
        compilationRepository.delete(compilation);
    }

    public CompilationDto get(Long id) {
        Compilation compilation = findCompilation(id);
        return compilationMapper.toCompilationDto(compilation);
    }

    public List<CompilationDto> find(Boolean pinned, int from, int size) {
        List<Long> ids = compilationRepository.findIds(pinned, new OffsetPageRequest(from, size));
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Compilation> compilations = compilationRepository.findWithEventsByIdIn(new LinkedHashSet<>(ids));
        return compilations.stream()
                .map(compilation -> {
                    CompilationDto dto =
                            compilationMapper.toCompilationDto(compilation);

                    dto.setEvents(loadEvents(
                            new ArrayList<>(compilation.getEventIds())
                    ));

                    return dto;
                })
                .toList();
    }

    private Compilation findCompilation(Long id) {
        return compilationRepository.findWithEventsById(id)
                .orElseThrow(() -> new NotFoundException("Подборка не найдена"));
    }

    private List<EventShortDto> loadEvents(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }

        List<Long> uniqueIds = ids.stream()
                .distinct()
                .toList();

        List<EventShortDto> events =
                eventsClient.getEventsByIds(uniqueIds);

        if (events == null) {
            throw new NotFoundException("Не удалось получить события");
        }

        Map<Long, EventShortDto> eventsById = events.stream()
                .collect(Collectors.toMap(
                        EventShortDto::getId,
                        event -> event,
                        (first, second) -> first
                ));

        if (!eventsById.keySet().containsAll(uniqueIds)) {
            throw new NotFoundException(
                    "Одно или несколько событий не найдены"
            );
        }

        return uniqueIds.stream()
                .map(eventsById::get)
                .toList();
    }
}
