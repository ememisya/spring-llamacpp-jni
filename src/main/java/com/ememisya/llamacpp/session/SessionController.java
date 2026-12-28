package com.ememisya.llamacpp.session;

import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Browser session lifecycle. The name never forms part of a saved chat. */
@RestController
@RequestMapping("/v1/session")
public class SessionController {
    /** Session owner registry. */
    private final SessionDirectory directory;

    /**
     * Connects the servlet lifecycle to worker ownership.
     * @param directory active session leases
     */
    public SessionController(final SessionDirectory directory) {
        this.directory = directory;
    }

    /**
     * Browser-supplied display name.
     * @param username browser display name
     */
    public record Login(String username) {
        /** @param username name to validate before opening an HTTP session */
        public Login {
            username = username == null ? "" : username.strip();
            if (username.isEmpty() || username.length() > 48 || username.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Enter a username of 1 to 48 characters");
            }
        }
    }

    /**
     * Opaque local cache namespace and the live username.
     * @param id request or session identifier
     * @param username browser display name
     */
    public record Identity(UUID id, String username) { }

    /**
     * Checks the cookie without allocating a session for a visitor.
     * @param request incoming request
     * @return active identity when signed in
     */
    @GetMapping
    public ResponseEntity<Identity> current(final HttpServletRequest request) {
        final Workspace workspace = directory.lookup(request.getSession(false), false);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(workspace == null ? null : new Identity(workspace.id, workspace.username));
    }

    /**
     * Claim a name using a fresh servlet cookie.
     * @param request incoming request
     * @param login requested display name
     * @return identity for this browser
     */
    @PostMapping
    public Identity start(final HttpServletRequest request, @RequestBody final Login login) {
        final var existing = request.getSession(false);
        if (existing != null) {
            final Workspace owner = directory.lookup(existing, true);
            if (owner != null) {
                if (owner.username.equalsIgnoreCase(login.username())) {
                    return new Identity(owner.id, owner.username);
                }
                throw new ResponseStatusException(HttpStatus.CONFLICT, "End the current session first");
            }
            request.changeSessionId();
        }
        final Workspace workspace = directory.claim(request.getSession(true), login.username());
        return new Identity(workspace.id, workspace.username);
    }

    /**
     * End the current session immediately.
     * @param request incoming request
     */
    @DeleteMapping
    public void end(final HttpServletRequest request) {
        final var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }

    /**
     * Retrieve the live browser state when switching devices.
     * @return most recent browser state
     */
    @GetMapping(value = "/browser", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> readBrowser() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Workspace.current().browser);
    }

    /**
     * Save transient UI state separately from durable, explicitly named saves.
     * @param request owner of the update
     * @param snapshot browser settings and any changed transcript
     */
    @PutMapping(value = "/browser", consumes = MediaType.APPLICATION_JSON_VALUE)
    public void updateBrowser(final HttpServletRequest request, @RequestBody final ObjectNode snapshot) {
        if (request.getContentLengthLong() > 32 * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        directory.update(request.getSession(false), snapshot);
    }
}
