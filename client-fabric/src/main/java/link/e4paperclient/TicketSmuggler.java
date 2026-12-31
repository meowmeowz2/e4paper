package link.e4paperclient;
import java.util.List;
public interface TicketSmuggler {
    void e4paper$setTicket(String ticket, List<DirectCandidate> candidates, String connectInput);
    String e4paper$getTicket();
    List<DirectCandidate> e4paper$getCandidates();
    String e4paper$getConnectInput();
}
