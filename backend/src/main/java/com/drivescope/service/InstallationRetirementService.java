package com.drivescope.service;

import com.drivescope.domain.*;
import com.drivescope.repository.*;
import com.drivescope.security.*;
import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Order(0)
@RequiredArgsConstructor
public class InstallationRetirementService implements CommandLineRunner {
    private final InstallationGate gate;
    private final InstallationRetirementRepository retirements;
    private final RetirementInventory inventory;
    private final UserRepository users;
    private final AuthSessionRepository sessions;
    private final AuditService audit;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;

    public record ProviderDecision(String action, String reference) {}
    public record Decision(String reason, String custodian, Set<UUID> transferTaskIds,
                           Map<String,ProviderDecision> providerDecisions) {}
    public record Receipt(String state, UUID decisionId, UUID authorizedBy, Instant authorizedAt, Instant completedAt,
                          String reason, String custodian, JsonNode inventory, int newlyDisabledAccounts,
                          long revokedSessions, String revokedService, List<UUID> transferredTaskIds,
                          List<UUID> closedTaskIds, JsonNode providerDecisions, long remainingEnabledAccounts, long remainingSessions) {}

    public Receipt complete(Decision decision) throws IOException {
        if (!gate.requests.isWriteLockedByCurrentThread()) throw new IllegalStateException("Use the installation retirement endpoint");
        if (decision.reason() == null || decision.reason().isBlank() || decision.reason().length() > 500
                || decision.custodian() == null || decision.custodian().isBlank() || decision.custodian().length() > 255)
            throw new IllegalArgumentException("Supply the retirement decision and the receiving custodian");

        var current = inventory.inspect();
        if (!current.blockers().isEmpty()) throw new IllegalArgumentException(String.join("; ", current.blockers()));
        var pending = new HashSet<UUID>();
        current.tasks().stream().filter(RetirementInventory.Task::needsTransfer).forEach(t -> pending.add(t.id()));
        if (!pending.equals(decision.transferTaskIds()))
            throw new IllegalArgumentException("Acknowledge each outstanding task for transfer to the named custodian");
        Map<String,ProviderDecision> providers = decision.providerDecisions() == null ? Map.of() : decision.providerDecisions();
        if (!providers.keySet().equals(Set.copyOf(current.providerCredentials())))
            throw new IllegalArgumentException("Account for every configured external service credential");
        for (var choice : providers.values()) {
            if (choice == null || choice.action() == null || !Set.of("ISSUER_REVOKED", "TRANSFERRED").contains(choice.action())
                    || choice.reference() == null || choice.reference().isBlank() || choice.reference().length() > 255
                    || choice.reference().codePoints().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Provide an issuer revocation or custody transfer and a reference of up to 255 printable characters");
        }
        AppUser actor = CurrentUser.require();
        InstallationRetirement plan = new InstallationRetirement();
        plan.authorizedBy = actor.getId();
        plan.reason = decision.reason().strip();
        plan.custodian = decision.custodian().strip();
        plan.inventoryJson = json.writeValueAsString(current);
        plan.providerDecisionsJson = json.writeValueAsString(providers);
        // Commit authorization first. A storage outage or interrupted shutdown leaves access closed and recovery retryable.
        transactions.executeWithoutResult(tx -> {
            retirements.save(plan);
            audit.record(actor, null, "RETIREMENT_AUTHORIZE", plan.decisionId, plan.reason);
        });
        return finish(plan);
    }

    private Receipt finish(InstallationRetirement plan) throws IOException {
        var snapshot = json.readValue(plan.inventoryJson, RetirementInventory.Inventory.class);
        Path marker = gate.root().resolve(".retired");
        if (plan.completedAt == null || !Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(gate.root());
            // POSIX record lock shared with every authenticated worker request. It drains direct and API-originated traffic.
            try (var channel = FileChannel.open(gate.root().resolve(".worker-access.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE); var ignored = channel.lock()) {
                if (!Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) {
                    if (plan.completedAt == null && !inventory.providerCredentials().equals(snapshot.providerCredentials())) {
                        // A direct worker configuration change raced the signed-off inventory. No credentials have been disabled.
                        transactions.executeWithoutResult(tx -> {
                            var actor = users.findById(plan.authorizedBy).orElseThrow();
                            audit.rejected(actor, "RETIREMENT_PROVIDER_SCOPE_CHANGED", plan.decisionId, 409);
                            retirements.deleteById(InstallationGate.ID);
                        });
                        throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                            "Worker credential inventory changed. Refresh and authorize the current inventory.");
                    }
                    Files.createFile(marker);
                }
                if (plan.completedAt == null) transactions.executeWithoutResult(tx -> {
                    var active = users.findAll().stream().filter(AppUser::isEnabled).toList();
                    plan.revokedAccounts = active.size();
                    var actor = users.findById(plan.authorizedBy).orElseThrow();
                    for (var user : active) {
                        user.setEnabled(false);
                        audit.record(actor, user.getOrganization(), "USER_DEACTIVATE", user.getId(), "retirement=" + plan.decisionId);
                    }
                    plan.revokedSessions = sessions.count();
                    sessions.deleteAllInBatch();
                    users.flush();
                    if (users.countByEnabledTrue() != 0 || sessions.count() != 0)
                        throw new IllegalStateException("Credential reconciliation incomplete");
                    plan.completedAt = Instant.now();
                    retirements.save(plan);
                    audit.record(actor, null, "WORKER_ACCESS_REVOKE", plan.decisionId, "local worker service");
                    audit.record(actor, null, "RETIREMENT_COMPLETE", plan.decisionId, "custodian=" + plan.custodian);
                });
            }
        }
        var transferred = snapshot.tasks().stream().filter(RetirementInventory.Task::needsTransfer).map(RetirementInventory.Task::id).toList();
        var closed = snapshot.tasks().stream().filter(task -> !task.needsTransfer()).map(RetirementInventory.Task::id).toList();
        // Use the committed timestamps for both the initial receipt and any receipt rebuilt after restart.
        var stored = retirements.findById(plan.id).orElseThrow();
        var receipt = new Receipt("COMPLETE", stored.decisionId, stored.authorizedBy, stored.authorizedAt, stored.completedAt,
            stored.reason, stored.custodian, json.readTree(stored.inventoryJson), stored.revokedAccounts, stored.revokedSessions,
            "DriveScope worker (X-Worker-Token)", transferred, closed, json.readTree(stored.providerDecisionsJson),
            users.countByEnabledTrue(), sessions.count());
        Path target = gate.root().resolve("retirement-receipt.json");
        Path staged = Files.createTempFile(gate.root(), ".receipt-", ".tmp");
        try {
            json.writerWithDefaultPrettyPrinter().writeValue(staged.toFile(), receipt);
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(staged); }
        return receipt;
    }

    @Override public void run(String... args) throws IOException { recover(); }

    @Scheduled(fixedDelayString = "PT1M")
    public void recover() throws IOException {
        var lock = gate.requests.writeLock();
        lock.lock();
        try {
            var plan = retirements.findById(InstallationGate.ID);
            if (plan.isPresent() && (plan.get().completedAt == null || !Files.exists(gate.root().resolve(".retired"), LinkOption.NOFOLLOW_LINKS)
                    || !Files.exists(gate.root().resolve("retirement-receipt.json"))))
                try { finish(plan.get()); }
                catch (org.springframework.web.server.ResponseStatusException changed) {
                    if (changed.getStatusCode().value() != 409) throw changed;
                    // The stale decision was rejected and removed, so the administrator can submit a new inventory.
                }
        } finally { lock.unlock(); }
    }
}
