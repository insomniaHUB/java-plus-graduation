package ewm.requests.dto;

public record EventRequestsCountDto(
        Long eventId,
        Long confirmedRequests
) {
}