package ewm.comments.service;

import ewm.client.EventClient;
import ewm.client.UserClient;
import dto.EventShortDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ewm.comments.dto.CommentDto;
import ewm.comments.dto.NewCommentDto;
import ewm.comments.dto.UpdateCommentDto;
import ewm.comments.mapper.CommentMapper;
import ewm.comments.model.Comment;
import ewm.comments.repository.CommentRepository;
import enums.State;
import exception.ConflictException;
import exception.NotFoundException;

@Service
@RequiredArgsConstructor
@Transactional
public class CommentService {
    private final CommentMapper commentMapper;
    private final CommentRepository commentRepository;
    private final UserClient userClient;
    private final EventClient eventRepository;

    public CommentDto createComment(NewCommentDto newCommentDto, Long userId, Long eventId) {
        checkUserExists(userId);
        EventShortDto event = eventRepository.getEventById(eventId);

        if (!event.getState().equals(State.PUBLISHED)) {
            throw new ConflictException("Нельзя оставить комментарий к неопубликованному событию");
        }

        Comment comment = commentMapper.toComment(newCommentDto);

        return commentMapper.toCommentDto(commentRepository.save(comment));
    }

    public CommentDto updateComment(UpdateCommentDto updateCommentDto, Long userId, Long commentId) {
        checkUserExists(userId);
        Comment comment = getOwnComment(userId, commentId);

        comment.setText(updateCommentDto.getText());
        return commentMapper.toCommentDto(commentRepository.save(comment));
    }

    public void deleteComment(Long userId, Long commentId) {
        checkUserExists(userId);
        Comment comment = getOwnComment(userId, commentId);

        commentRepository.delete(comment);
    }

    private void checkUserExists(Long userId) {
        if (userClient.getUserById(userId) == null) {
            throw new NotFoundException("Пользователь не найден");
        }
    }

    private Comment getOwnComment(Long userId, Long commentId) {
        return commentRepository.findByIdAndAuthorId(commentId, userId)
                .orElseThrow(() -> new NotFoundException("Комментарий не найден"));
    }
}
