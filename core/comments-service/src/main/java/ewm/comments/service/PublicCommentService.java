package ewm.comments.service;

import ewm.client.EventClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ewm.comments.dto.CommentDto;
import ewm.comments.mapper.CommentMapper;
import ewm.comments.repository.CommentRepository;
import common.OffsetPageRequest;
import exception.NotFoundException;
import exception.ValidationException;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PublicCommentService {
    private final CommentRepository commentRepository;
    private final EventClient eventClient;
    private final CommentMapper commentMapper;

    public List<CommentDto> findForEvent(Long eventId, int from, int size) {
        if (from < 0 || size <= 0) {
            throw new ValidationException("from должен быть неотрицательным, size — положительным");
        }
        if (eventClient.getEventById(eventId) == null) {
            throw new NotFoundException("Опубликованное событие не найдено");
        }
        return commentRepository.findByEventIdOrderByCreatedOnDescIdDesc(eventId, new OffsetPageRequest(from, size))
                .stream()
                .map(commentMapper::toCommentDto)
                .toList();
    }
}
