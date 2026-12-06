package ewm.comments.mapper;

import org.springframework.stereotype.Component;
import ewm.comments.dto.CommentDto;
import ewm.comments.dto.NewCommentDto;
import ewm.comments.model.Comment;
import org.mapstruct.Mapping;

@Component
public interface CommentMapper {
    @Mapping(target = "authorName", ignore = true)
    @Mapping(target = "eventId", source = "eventId")
    CommentDto toCommentDto(Comment comment);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "eventId", ignore = true)
    @Mapping(target = "authorId", ignore = true)
    @Mapping(target = "createdOn", ignore = true)
    Comment toComment(NewCommentDto newCommentDto);
}
