"""Static regression contract for multi-listener ACK/peer ingress ownership.

These checks guard source-level ownership handoff. Android unit tests and real-device
STA/AP delivery tests remain separate acceptance layers.
"""
from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
SERVICE = ROOT / "app/src/main/java/com/example/devicefinder/TrackingService.java"


class LanChatIngressOwnershipContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = SERVICE.read_text(encoding="utf-8")

    def _method(self, signature, next_signature):
        start = self.source.index(signature)
        end = self.source.index(next_signature, start)
        return self.source[start:end]

    def test_secondary_receive_loop_passes_immutable_path_and_generation(self):
        method = self._method(
            "private void startSecondaryLanChatListener(",
            "private boolean isSecondaryPathStillPlanned(",
        )
        self.assertIn(
            "handleSecondaryLanRealtimePacket(socket, packet, receivedAt, secondaryIngressContext)",
            method,
        )
        secondary_handler = self._method(
            "void handleSecondaryLanRealtimePacket(",
            "private static boolean isDatagramFromLanPath(",
        )
        self.assertIn(
            "handleLanRealtimePacket(socket, packet, packetReceivedAtElapsedMs, ingressContext)",
            secondary_handler,
        )
        self.assertIn("isCurrentSecondaryLanChatListener(instance, socket, lease)", method)

    def test_ack_ingress_lease_must_match_exact_socket_path_and_generation(self):
        method = self._method(
            "private boolean handleAuthenticatedLanPacket(",
            "private boolean isCurrentLanChatIngress(",
        )
        self.assertIn("ingressContext.pathFingerprint", method)
        self.assertIn("ingressContext.listenerGeneration", method)
        self.assertIn("LanChatDispatchContext ingressContext", method)
        self.assertIn("verifiedIngressContext.isCurrent()", method)
        executable = "\n".join(
            line for line in method.splitlines()
            if not line.lstrip().startswith("//")
        )
        self.assertNotIn("rescueSocketPathFingerprint", executable)

        self.assertIn("LanPeerChallengeAckPolicy.evaluate(", method)
        self.assertIn("ackIngressPath != null && ackIngressGeneration >= 0L", method)
        self.assertIn("challengeIngress.matches(ackIngressPath, socket", method)
        self.assertIn("verifiedIngressContext.isCurrent()", method)


    def test_peer_ack_rejection_diagnostics_are_correlated_and_bounded(self):
        method = self._method(
            "private boolean handleAuthenticatedLanPacket(",
            "private boolean isCurrentLanChatIngress(",
        )
        self.assertIn("logPeerChallengeAckRejectedOnce(nonce, ackRejection.name()", method)
        self.assertIn("peerChallengeTraceId(nonce)", method)
        self.assertIn("P2P peer route verified challenge=", method)
        self.assertIn("pendingPeerChallengeRejectionLogged.clear()", self.source)
        self.assertIn("pendingPeerChallengeRejectionLogged.remove(nonce)", self.source)
        self.assertIn("P2P peer.challenge timeout challenge=", self.source)
        policy = (ROOT / "app/src/main/java/com/example/devicefinder/LanPeerChallengeAckPolicy.java").read_text(
            encoding="utf-8"
        )
        for reason in (
            "NO_LIVE_INGRESS", "UNKNOWN_OR_EXPIRED_NONCE", "CHALLENGE_PATH_MISMATCH",
            "STALE_INGRESS", "INVALID_SOURCE_PORT", "DIRECTED_PEER_MISMATCH",
            "DIRECTED_ENDPOINT_MISMATCH",
        ):
            self.assertIn(reason, policy)

    def test_peer_challenge_dispatch_result_requires_successful_datagram(self):
        send = self._method(
            "private void sendPeerHello(LanChatDispatchContext dispatchContext, DatagramSocket socket,",
            "private LanChatDispatchContext captureLanChatDispatchContext(",
        )
        self.assertIn("int attemptedCount = 0", send)
        self.assertIn("int sentCount = 0", send)
        self.assertIn("attemptedCount++", send)
        self.assertIn("sentCount++", send)
        self.assertIn("if (sentCount == 0)", send)
        self.assertIn("P2P peer.hello dispatch_failed challenge=", send)
        self.assertIn("LAN peer beacon creation failed challenge=", send)
        self.assertIn('"challenge_timeout_schedule"', send)
        self.assertIn("clearPendingPeerChallenge(nonce)", send)
        self.assertIn('" status=" + (sentCount < attemptedCount ? "partial" : "sent")', send)
        self.assertLess(send.index("if (sentCount == 0)"), send.index("scheduleLanChatTask("))

    def test_peer_ack_admission_failures_keep_the_challenge_correlation(self):
        peer_ack = self._method(
            'if ("peer.ack".equals(type))',
            'if ("chat.ack".equals(type))',
        )
        self.assertIn("final String challengeTraceId = peerChallengeTraceId(nonce)", peer_ack)
        for stage in (
            "store_unavailable", "ingress_before_store", "peer_store",
            "ingress_after_store", "registry", "ingress_after_registry",
            "registry_marker", "ingress_after_marker", "control_queue",
        ):
            self.assertIn('"' + stage + '"', peer_ack)
        self.assertIn("logPeerChallengeStageFailure(challengeTraceId", peer_ack)
        helper = self._method(
            "private void logPeerChallengeStageFailure(",
            "private void logPeerChallengeTimeout(",
        )
        self.assertIn("challenge=", helper)
        self.assertIn("FileLogger.log(this, \"CHAT\",", helper)
        self.assertNotIn("FileLogger.logD(", helper)
        self.assertIn("stage=", helper)
        self.assertIn("reason=", helper)
        self.assertIn("path=", helper)

    def test_listener_context_is_captured_after_runtime_lease_publication(self):
        primary = self._method(
            "private void startRescueListener()",
            "private void releaseLanMulticastLock(",
        )
        self.assertLess(
            primary.index("lanChatListenerRuntime.register("),
            primary.index("LanChatDispatchContext.capture(lanChatListenerRuntime, publishedSocket"),
        )
        self.assertIn("LanChatDispatchContext.capture(lanChatListenerRuntime, socket,", self.source)
        self.assertIn(
            "handleLanRealtimePacket(socket, packet, packetReceivedAtElapsedMs, ingressContext)",
            self.source,
        )

    def test_async_chat_and_fragment_ack_keep_ingress_socket_and_epoch(self):
        method = self._method(
            "private boolean handleAuthenticatedLanPacket(",
            "private boolean isCurrentLanChatIngress(",
        )
        self.assertIn("captureAckIngressReceipt(", method)
        self.assertLess(
            method.index("captureAckIngressReceipt("),
            method.index("lanChatAckExecutor.execute(() -> processAuthenticatedLanChatAck("),
        )
        self.assertIn(
            "processAuthenticatedLanChatAck(\n"
            "                            messageId, senderId, sourceAddress, sourcePort, store,\n"
            "                            ingressContext, packetReceivedAtElapsedMs, true, ackReceipt)",
            method,
        )
        self.assertIn(
            "processAuthenticatedLanChatFragmentAck(\n"
            "                            messageId, senderId, sourceAddress, sourcePort, fragmentIndex,\n"
            "                            store, ingressContext, packetReceivedAtElapsedMs, true, ackReceipt)",
            method,
        )

    def test_ack_commit_requires_current_path_and_peer_route_or_single_path_legacy(self):
        ack = self._method(
            "private void processAuthenticatedLanChatAck(",
            "private boolean sendAuthenticatedChatAck(",
        )
        self.assertIn("ingressContext.isCurrent()", ack)
        self.assertIn(
            "findCurrentPeerRouteBinding(senderId, ingressPath,\n"
            "                        ingressSocket, ingressGeneration,",
            ack,
        )
        self.assertIn("lanChatPathRegistry.unicastListenerCount() == 1", ack)
        self.assertIn("allowLegacyEndpointFallback", ack)

        fragment = self._method(
            "private void processAuthenticatedLanChatFragmentAck(",
            "private void processAuthenticatedLanChatAck(",
        )
        self.assertIn("ingressContext.isCurrent()", fragment)
        self.assertIn("findCurrentPeerRouteBinding(senderId, ingressPath,", fragment)
        self.assertIn("lanChatPathRegistry.unicastListenerCount() == 1", fragment)

    def test_fragment_continuation_keeps_original_path_context_and_coalesces_per_lease(self):
        scheduler = self._method(
            "private void scheduleLanChatFragmentWindowAdvance(",
            "private void advanceLanChatFragmentWindow(",
        )
        self.assertIn("ingressContext.isCurrent()", scheduler)
        self.assertIn("ingressContext.pathFingerprint", scheduler)
        self.assertIn("ingressContext.listenerGeneration", scheduler)
        self.assertIn("ingressContext.lease.resourceLeaseId", scheduler)
        self.assertIn("advanceLanChatFragmentWindow(messageId, peerId, sourceAddress, sourcePort,", scheduler)
        self.assertIn("                                ingressContext);", scheduler)

    def test_chat_udp_send_occurs_only_inside_service_and_path_dispatch_gate(self):
        send = self._method(
            "private void sendLanUdpPacket(",
            "private void broadcastLanPeerHello(",
        )
        path_sender = (
            Path(__file__).resolve().parents[1]
            / "app/src/main/java/com/example/devicefinder/LanChatPathDatagramSender.java"
        ).read_text(encoding="utf-8")
        self.assertIn("lanChatPathDatagramSender.send(dispatchContext, packet)", send)
        self.assertIn("context.dispatch(gate, lifecycle", path_sender)
        self.assertIn("socket.send(packet);", path_sender)
        self.assertLess(path_sender.index("context.dispatch("), path_sender.index("socket.send(packet);"))
        self.assertIn("if (!dispatched) throw new SocketException", path_sender)
        self.assertNotIn("sendLanUdpPacket(socket,", self.source)
        self.assertNotIn("sendLanUdpPacket(peerSocket,", self.source)


    def test_ack_timeout_preserves_verified_routes_and_coalesces_outbox_recovery(self):
        completion = self._method(
            "private void completeLanChatAckWindow(",
            "private boolean tryLanChatFallbackDispatch(",
        )
        self.assertIn("store.getTargetAckProgress(messageId)", completion)
        self.assertIn("store.allTargetsAcked(messageId)", completion)
        self.assertIn("保留已验证路由", completion)
        self.assertIn("lanChatRouteRefreshPending.set(true)", completion)
        self.assertIn("requestLanChatRetryPlan()", completion)
        self.assertNotIn("invalidatePath(", completion)
        self.assertNotIn("removePeerRoute(", completion)
        self.assertNotIn("lanChatPathRegistry.remove", completion)

        planner = self._method(
            "private void scheduleLanChatRetryPlan(",
            "private void scheduleLanChatRetryFromOutbox(",
        )
        self.assertIn("lanChatRetryPlanPending.compareAndSet(false, true)", planner)
        self.assertIn("lanChatRetryInFlight.get()", planner)

    def test_ack_timeout_does_not_claim_immediate_alternate_path_dispatch(self):
        completion = self._method(
            "private void completeLanChatAckWindow(",
            "private boolean tryLanChatFallbackDispatch(",
        )
        self.assertNotIn("tryLanChatFallbackDispatch(", completion)
        self.assertIn("requestLanChatRetryPlan()", completion)
        # Silent UDP loss is currently handled by the durable Outbox policy.
        # A future fast alternate-path retry must add per-peer/path cooldown state,
        # not turn a missing ACK into global route invalidation or an unbounded loop.

    def test_primary_send_failure_uses_bounded_verified_fallback_bindings(self):
        helper = self._method(
            "private boolean tryLanChatFallbackDispatch(",
            "private void sendLanUdpPacket(",
        )
        self.assertIn("lanChatListenerRuntime.unicastListenerCount() <= 1", helper)
        self.assertIn("LanAdaptiveRouteSelector.selectFallbackBindings(", helper)
        self.assertIn("LanAdaptiveRouteSelector.MAX_FALLBACK_ROUTES", helper)
        self.assertIn("LanChatDispatchContext.capture(", helper)
        self.assertIn("context.isCurrent()", helper)
        self.assertIn("isCurrentLanChatTargetBinding(fallback", helper)
        self.assertIn("store.markAttempt(messageId, peerId, endpointKey", helper)
        self.assertIn('dispatchLanChatTargetPacket(messageId, peerId, store, context, packet, "CHAT_UNICAST_FALLBACK", -1, false)', helper)
        self.assertIn("CHAT_FRAGMENT_UNICAST_FALLBACK", helper)
        self.assertIn("store.recordSuccessfulSendEndpoint(", helper)
        self.assertIn("if (dispatched)", helper)
        self.assertIn("P2P fallback partial window", helper)

        sender = self._method(
            "private void transmitLocalUdpMessageInternal(",
            "private boolean hasFreshLanChatPeerRoute(",
        )
        self.assertIn("tryLanChatFallbackDispatch(", sender)
        self.assertIn("routeBinding != null", sender)

    def test_peer_challenge_nonce_is_bound_to_egress_listener_epoch(self):
        self.assertIn("pendingPeerChallengeIngress", self.source)
        self.assertIn("registerPendingPeerChallengeIngress(nonce, dispatchContext)", self.source)
        self.assertIn("registerPendingPeerChallengeIngress(nonce, socketDispatchContext)", self.source)
        self.assertEqual(
            self.source.count("pendingPeerChallenges.put("),
            self.source.count("registerPendingPeerChallengeIngress(nonce, dispatchContext)")
            + self.source.count("registerPendingPeerChallengeIngress(nonce, socketDispatchContext)"),
        )
        self.assertIn("lanChatListenerRuntime.getBySocket(socket)", self.source)
        self.assertIn("return lease == null ? null : LanChatDispatchContext.capture(lanChatListenerRuntime,", self.source)
        self.assertNotIn("for (LanChatListenerRuntime.Lease lease : lanChatListenerRuntime.snapshot())", self.source)
        self.assertIn("challengeIngress.matches(ackIngressPath, socket,", self.source)
        self.assertIn("ingressContext.lease.resourceLeaseId", self.source)
        self.assertIn("pendingPeerChallengeIngress.clear()", self.source)
        clear = self._method(
            "private void clearPendingPeerChallenge(",
            "private void sendPeerHello(",
        )
        self.assertIn("pendingPeerChallengeIngress.remove(nonce)", clear)
        peer_ack = self._method(
            'if ("peer.ack".equals(type))',
            'if ("chat.ack".equals(type))',
        )
        self.assertLess(
            peer_ack.index("challengeIngress.matches(ackIngressPath, socket,"),
            peer_ack.index("store.upsertPeer("),
        )
        self.assertIn(
            "pendingPeerChallengeIngress.remove(nonce, challengeIngress)", peer_ack
        )

    def test_peer_wide_cache_cannot_suppress_path_scoped_discovery(self):
        helper = self._method(
            "private boolean hasFreshLanChatPeerRoute(",
            "private boolean isCurrentLanChatSendBinding(",
        )
        self.assertIn("LanAdaptiveRouteSelector.selectPrimaryBinding(", helper)
        self.assertIn("lanChatPathRegistry.isCurrentBinding(binding)", helper)

        hello = self._method(
            'if ("peer.hello".equals(type))',
            'if ("peer.ack".equals(type))',
        )
        self.assertIn("findCurrentPeerRouteBinding(", hello)
        self.assertIn("senderId, helloIngressPath, replySocket, replyContext.listenerGeneration", hello)
        self.assertIn("captureUnicastReplyContext(", hello)
        self.assertIn("helloIngressContext.role == LanChatListenerKey.Role.BROADCAST_INGRESS", hello)
        self.assertIn("lanChatPathRegistry.unicastListenerCount() <= 1", hello)

    def test_peer_wide_sqlite_endpoint_is_challenge_candidate_not_payload_authorization(self):
        sender = self._method(
            "private void transmitLocalUdpMessageInternal(",
            "private boolean hasFreshLanChatPeerRoute(",
        )
        self.assertIn("target.endpointIp == null || target.endpointIp.isEmpty()", sender)
        self.assertIn("sendDirectedPeerChallenge(socketDispatchContext, socket, challengePeerId, savedAddress, challengePort)", sender)
        self.assertIn("directed-challenge candidate by default", sender)
        self.assertNotIn("dispatchEndpoints.put(target.peerId, cachedRoute)", sender)
        binding_guard = self._method(
            "private boolean isCurrentLanChatSendBinding(",
            "private void scheduleLanChatFragmentWindowAdvance(",
        )
        self.assertIn("lanChatPathRegistry.isCurrentBinding(binding)", binding_guard)
        self.assertIn("return false;", binding_guard)
        self.assertNotIn("listenerCount() == 1", binding_guard)
        self.assertIn("dispatchBindings.put(target.peerId, liveBinding)", sender)
        target_guard = self._method(
            "private boolean isCurrentLanChatTargetBinding(",
            "private void scheduleLanChatFragmentWindowAdvance(",
        )
        self.assertIn("store.hasFreshVerifiedPeerRoute(peerId", target_guard)
        self.assertIn("lanChatListenerRuntime.unicastListenerCount() != 1", target_guard)
        self.assertIn("LanChatCachedRoutePolicy.isEligible", target_guard)
        self.assertIn("DatagramSocket peerSocket = routeBinding == null ? socket : routeBinding.listener.socket", sender)

        self.assertIn("hasFreshLanChatPeerRoute(target.peerId)", self.source)
        self.assertIn("hasFreshLanChatPeerRoute(challengePeerId)", self.source)
        self.assertNotIn("verifiedChatPeers.containsKey(target.peerId)", self.source)
        self.assertNotIn("verifiedChatPeers.containsKey(challengePeerId)", self.source)

    def test_peer_ack_route_admission_is_atomic_with_listener_epoch(self):
        registry = (
            ROOT / "app/src/main/java/com/example/devicefinder/LanChatPathRegistry.java"
        ).read_text(encoding="utf-8")
        self.assertIn(
            "DatagramSocket expectedSocket, long expectedGeneration", registry
        )
        self.assertIn("listener.socket != expectedSocket", registry)
        self.assertIn("listener.generation != expectedGeneration", registry)
        self.assertIn(
            "Ingress listener epoch changed before peer route admission", registry
        )

        peer_ack = self._method(
            'if ("peer.ack".equals(type))',
            'if ("chat.ack".equals(type))',
        )
        self.assertIn(
            "verifiedAt, verifiedAt + 120_000L,\n"
            "                                            socket, verifiedListenerGeneration)",
            peer_ack,
        )
        self.assertIn('logPeerChallengeStageFailure(challengeTraceId, "registry"', peer_ack)
        self.assertIn("verifiedIngressContext.isCurrent()", peer_ack)
        self.assertIn("store.markPeerRouteRegistryAdmitted(", peer_ack)
        self.assertLess(
            peer_ack.index('logPeerChallengeStageFailure(challengeTraceId, "registry"'),
            peer_ack.index("store.markPeerRouteRegistryAdmitted("),
        )
        self.assertLess(
            peer_ack.index("store.markPeerRouteRegistryAdmitted("),
            peer_ack.index("verifiedChatPeers.put(senderId,"),
        )
        post_admission_guard = peer_ack.index(
            "verifiedIngressContext.isCurrent()",
            peer_ack.index("store.markPeerRouteRegistryAdmitted("),
        )
        self.assertLess(post_admission_guard, peer_ack.index("verifiedChatPeers.put(senderId,"))
        store = (
            ROOT / "app/src/main/java/com/example/devicefinder/LanChatStore.java"
        ).read_text(encoding="utf-8")
        self.assertIn('v.put("verified_route_admitted", 0)', store)
        self.assertIn('AND verified_route_admitted=1 LIMIT 1', store)
        self.assertIn('values.put("verified_route_admitted", 1)', store)

    def test_duplicate_chat_message_collects_per_ingress_ack_targets(self):
        source = self.source
        self.assertIn("pendingLanChatV2Receives.putIfAbsent(", source)
        self.assertIn("pendingReceive.addAckTarget(ackTarget)", source)
        receive_class = self._method(
            "private static final class PendingLanChatReceive",
            "private final java.util.concurrent.ConcurrentHashMap<String, PendingLanChatReceive>",
        )
        self.assertIn("MAX_ACK_TARGETS = 8", receive_class)
        self.assertIn("ackTargets.size() >= MAX_ACK_TARGETS", receive_class)
        self.assertIn("existing.socket == candidate.socket", receive_class)
        self.assertIn("existing.generation == candidate.generation", receive_class)
        self.assertIn("java.util.Objects.equals(existing.pathFingerprint, candidate.pathFingerprint)", receive_class)
        self.assertIn("existing.ingressContext.lease.resourceLeaseId", receive_class)
        self.assertIn("pendingReceive.completed && pendingReceive.stored", source)
        self.assertIn("new java.util.ArrayList<>(pendingReceive.ackTargets)", source)
        self.assertIn("pendingLanChatV2Receives.remove(receiveKey, pendingReceive)", source)

        receive = self._method(
            'if ("chat.message".equals(type))',
            "private boolean sendLanChatReceiveAck(",
        )
        self.assertEqual(receive.count("persistIncomingLanChat(senderId, messageId, body"), 1)
        self.assertIn("sendLanChatReceiveAck(\n                            ackTarget, senderId, messageId)", receive)
        ack = self._method(
            "private boolean sendLanChatReceiveAck(",
            "private boolean isCurrentLanChatIngress(",
        )
        self.assertIn("target.ingressContext == null || !target.ingressContext.isCurrent()", ack)
        self.assertIn("sendAuthenticatedChatAck(target.ingressContext, target.socket, target.address, target.port,", ack)

    def test_secondary_listener_releases_socket_before_owner_handoff(self):
        stop = self._method(
            "private void stopSecondaryLanChatListener(",
            "private boolean isCurrentSecondaryLanChatListener(",
        )
        self.assertLess(
            stop.index("revokeLanChatListenerResource(instance)"),
            stop.index("socket.close()"),
        )
        self.assertLess(
            stop.index("socket.close()"),
            stop.index("lanChatListenerRuntime.removeInstance(instance)"),
        )
        receive = self._method(
            "private void startSecondaryLanChatListener(",
            "private boolean isSecondaryPathStillPlanned(",
        )
        receive_finally = receive[receive.index("} finally {"):]
        self.assertLess(
            receive_finally.index("revokeLanChatListenerResource(instance)"),
            receive_finally.index("socket.close()"),
        )
        self.assertLess(
            receive_finally.index("socket.close()"),
            receive_finally.index("lanChatListenerRuntime.removeInstance(instance)"),
        )
        self.assertIn("Secondary ingress is intentionally authenticated P2P only", receive)
        receive_code = "\n".join(
            line for line in receive.splitlines()
            if not line.lstrip().startswith("//")
        )
        self.assertNotIn("FIND_ME_", receive_code)
        self.assertNotIn("lanUdpCommandDeduplicator.shouldAccept(", receive_code)

        primary = self.source[
            self.source.index("private void startRescueListener()"):
            self.source.index("private void releaseLanMulticastLock()")
        ]
        primary_finally = primary[primary.index("} finally {"):]
        self.assertLess(
            primary_finally.index("rescueSocket.close()"),
            primary_finally.index("lanChatListenerRuntime.removeInstance(listenerInstance)"),
        )

        primary_ingress = self.source.index(
            "if (handleLanRealtimePacket(rescueSocket, packet,"
        )
        primary_legacy = self.source.index(
            'if (message.startsWith("FIND_ME_ALARM:")', primary_ingress
        )
        primary_dedup = self.source.index(
            "lanUdpCommandDeduplicator.shouldAccept(", primary_ingress
        )
        self.assertLess(primary_ingress, primary_legacy)
        self.assertLess(primary_legacy, primary_dedup)

    def test_stale_primary_finally_cannot_clear_or_retire_replacement_socket_owner(self):
        primary = self._method(
            "private void startRescueListener()",
            "private void releaseLanMulticastLock()",
        )
        finally_block = primary[primary.index("} finally {"):]
        socket_ref_guard = finally_block.index("if (rescueSocketRef == rescueSocket")
        socket_ref_clear = finally_block.index("rescueSocketRef = null", socket_ref_guard)
        close_old_socket = finally_block.index("rescueSocket.close()")
        remove_old_owner = finally_block.index(
            "lanChatListenerRuntime.removeInstance(listenerInstance)"
        )
        active_owner_check = finally_block.index(
            "activeLanChatListenerInstance == listenerInstance"
        )
        self.assertLess(socket_ref_guard, socket_ref_clear)
        self.assertLess(close_old_socket, remove_old_owner)
        self.assertLess(remove_old_owner, active_owner_check)
        self.assertIn("rescueListenerThread == Thread.currentThread()", finally_block)
        self.assertNotIn("rescueSocketRef.close()", finally_block)
        self.assertIn("listenerGeneration != lanSocketGeneration.get()", finally_block)

    def test_inbound_chat_ack_is_sent_on_the_socket_that_received_the_message(self):
        method = self._method(
            "private boolean handleAuthenticatedLanPacket(",
            "private boolean isCurrentLanChatIngress(",
        )
        self.assertIn("new PendingLanChatAckTarget(", method)
        self.assertIn("packet.getAddress(), packet.getPort(),", method)
        ack_helper = self._method(
            "private boolean sendLanChatReceiveAck(",
            "private boolean isCurrentLanChatIngress(",
        )
        self.assertIn(
            "sendAuthenticatedChatAck(target.ingressContext, target.socket, target.address, target.port,", ack_helper
        )
        self.assertIn(
            "processAuthenticatedLanChatFragment(\n"
            "                            socket, ackAddress, ackPort, senderId, messageId, targetId,",
            method,
        )


    def test_async_ingress_is_invalid_immediately_when_service_teardown_begins(self):
        current = self._method(
            "private boolean isCurrentLanChatIngress(",
            "private boolean hasFreshLanChatPeerRoute(",
        )
        self.assertIn("serviceDestroyed || path == null", current)
        self.assertLess(
            current.index("serviceDestroyed"),
            current.index("lanChatPathRegistry.getListener(path)"),
        )

        hello = self._method(
            'if ("peer.hello".equals(type))',
            'if ("peer.ack".equals(type))',
        )
        first_guard = hello.index(
            "helloIngressContext == null || !helloIngressContext.isCurrent()"
        )
        persist = hello.index("store.observePeer(")
        second_guard = hello.index(
            "helloIngressContext == null || !helloIngressContext.isCurrent()", first_guard + 1
        )
        reply = hello.index("sendLanUdpPacket(replyContext, response, \"PEER_ACK_V2\")")
        self.assertIn("captureUnicastReplyContext(", hello)
        self.assertIn("replyContext == null", hello)
        self.assertLess(first_guard, persist)
        self.assertLess(persist, second_guard)
        self.assertLess(second_guard, reply)


if __name__ == "__main__":
    unittest.main()
