package com.saurabh.offgridchat.repository

import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.saurabh.offgridchat.database.*
import com.saurabh.offgridchat.protocol.*
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class GroupReceiveResult(val accepted: Boolean, val inserted: GroupMessageEntity? = null, val wasRead: Boolean = false)

@Singleton
class GroupRepository @Inject constructor(private val db: AppDatabase) {
    val dao = db.groupDao()
    private val chats = db.chatDao()
    private val recoveryMutex = Mutex()
    private var recovered = false
    suspend fun recoverInterruptedAttempts() = recoveryMutex.withLock {
        if (!recovered) {
            dao.recoverInterruptedAttempts()
            recovered = true
        }
    }
    fun groups() = dao.groups()

    private fun deliveries(groupId: String, itemId: String, kind: String, payload: String,
        members: List<GroupMemberEntity>, sender: String) = members.filter { !it.left && it.nodeId != sender }.map {
        GroupDeliveryEntity(groupId, itemId, it.nodeId, UUID.randomUUID().toString(), kind, payload)
    }

    suspend fun create(name: String, local: GroupMemberEntity, selected: List<GroupMemberEntity>): String = db.withTransaction {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val members = (listOf(local) + selected).map { it.copy(groupId = id, joinedAt = now, left = false) }
        val manifest = GroupEnvelope.manifest(id, name.trim(), local.nodeId, now, members)
        GroupEnvelope.members(JSONObject(manifest)) // Validate size, identities and names before writing.
        for (member in selected) require(chats.canConnectIdentity(member.nodeId, true)) { "A selected peer is blocked or rejected" }
        dao.insertGroup(GroupEntity(id, name.trim(), local.nodeId, now, manifest))
        dao.insertMembers(members)
        val payload = GroupEnvelope.payload(GroupEnvelope.INVITE, id, id).put("manifest", JSONObject(manifest)).toString()
        dao.insertDeliveries(deliveries(id, id, GroupEnvelope.INVITE, payload, members, local.nodeId))
        id
    }

    /**
     * Only the creator can add members, because receivers trust membership signed by the creator only.
     * Anyone who was ever a member is skipped: a device that left keeps rejecting this group.
     */
    suspend fun addMembers(groupId: String, localNode: String, selected: List<GroupMemberEntity>) = db.withTransaction {
        val group = requireNotNull(dao.group(groupId))
        require(!group.left && group.creatorNodeId == localNode) { "Only the group creator can add members" }
        val current = dao.members(groupId)
        require(selected.isNotEmpty() && selected.none { new -> current.any { it.nodeId == new.nodeId } }) {
            "Select people who are not in this group yet"
        }
        val now = System.currentTimeMillis()
        val added = selected.map { it.copy(groupId = groupId, joinedAt = now, left = false) }
        val existing = current.filter { !it.left }
        require(existing.size + added.size <= GroupEnvelope.MAX_MEMBERS) { "A group can have up to ${GroupEnvelope.MAX_MEMBERS} members" }
        val manifest = JSONObject(GroupEnvelope.manifest(groupId, group.groupName, localNode, group.createdAt, existing + added))
        GroupEnvelope.members(manifest) // Validate size, identities and names before writing.
        for (member in added) require(chats.canConnectIdentity(member.nodeId, true)) { "A selected peer is blocked or rejected" }
        dao.insertMembers(added)
        val invite = GroupEnvelope.payload(GroupEnvelope.INVITE, groupId, groupId).put("manifest", manifest).toString()
        dao.insertDeliveries(deliveries(groupId, groupId, GroupEnvelope.INVITE, invite, added, localNode))
        val updateId = UUID.randomUUID().toString()
        val update = GroupEnvelope.payload(GroupEnvelope.ADD, groupId, updateId).put("manifest", manifest).toString()
        dao.insertDeliveries(deliveries(groupId, updateId, GroupEnvelope.ADD, update, existing, localNode))
    }

    /** Only the creator can remove members. The removed device is told too, so it stops using the group. */
    suspend fun removeMember(groupId: String, localNode: String, node: String) = db.withTransaction {
        val group = requireNotNull(dao.group(groupId))
        require(!group.left && group.creatorNodeId == localNode) { "Only the group creator can remove members" }
        val members = dao.members(groupId)
        require(node != localNode && members.any { it.nodeId == node && !it.left }) { "This person is not in the group" }
        val id = UUID.randomUUID().toString()
        val payload = GroupEnvelope.payload(GroupEnvelope.REMOVE, groupId, id).put("node", node).toString()
        dao.insertDeliveries(deliveries(groupId, id, GroupEnvelope.REMOVE, payload, members, localNode))
        dao.leaveMember(groupId, node)
    }

    suspend fun send(groupId: String, sender: String, text: String): String = db.withTransaction {
        val group = requireNotNull(dao.group(groupId))
        require(!group.left && text.isNotBlank() && text.length <= GroupEnvelope.MAX_TEXT)
        val members = dao.members(groupId)
        val self = members.single { it.nodeId == sender && !it.left }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        check(dao.insertMessage(GroupMessageEntity(id, groupId, sender, self.displayName, text, now, true, "")) != -1L)
        val payload = GroupEnvelope.payload(GroupEnvelope.MESSAGE, groupId, id)
            .put("text", text).put("time", now).toString()
        dao.insertDeliveries(deliveries(groupId, id, GroupEnvelope.MESSAGE, payload, members, sender))
        id
    }

    suspend fun leave(groupId: String, localNode: String) = db.withTransaction {
        val group = requireNotNull(dao.group(groupId))
        if (group.left) return@withTransaction
        val members = dao.members(groupId)
        val id = UUID.randomUUID().toString()
        val payload = GroupEnvelope.payload(GroupEnvelope.LEAVE, groupId, id).toString()
        dao.insertDeliveries(deliveries(groupId, id, GroupEnvelope.LEAVE, payload, members, localNode))
        dao.leaveMember(groupId, localNode)
        dao.leaveGroup(groupId)
    }

    /**
     * Removes the group from this phone, leaving it first if needed. The group row remains hidden, so old
     * invitations can't bring the group back and the leave notice can still be sent.
     */
    suspend fun delete(groupId: String, localNode: String) = db.withTransaction {
        leave(groupId, localNode)
        dao.deleteMessages(groupId)
        dao.clearPayloads(groupId) // Queued copies of messages contain their text too.
        dao.markDeleted(groupId)
    }

    /** Called only after packet signature, identity binding and AES-GCM authentication succeeded. */
    suspend fun receive(packet: MeshPacket, plaintext: String, localNode: String,
        request: ConnectionRequestEntity, policy: ConnectionPolicy): GroupReceiveResult = db.withTransaction {
        val invalid = GroupReceiveResult(false)
        val envelope = try { JSONObject(plaintext) } catch (_: Exception) { return@withTransaction invalid }
        if (envelope.optInt("v") != 1) return@withTransaction invalid
        val groupId = envelope.optString("groupId")
        val itemId = envelope.optString("itemId")
        if (!GroupEnvelope.validId(groupId) || !GroupEnvelope.validId(itemId)) return@withTransaction invalid
        val group = dao.group(groupId)
        val kind = envelope.optString("kind")
        // Handled before the tombstone check, so a repeated removal notice is still acknowledged.
        if (kind == GroupEnvelope.REMOVE) return@withTransaction GroupReceiveResult(
            receiveRemoval(packet, envelope.optString("node"), group, localNode, request, policy)
        )
        if (group?.left == true) return@withTransaction invalid // Durable leave tombstone; old invites cannot re-add us.
        if (kind == GroupEnvelope.INVITE) {
            val manifest = envelope.optJSONObject("manifest") ?: return@withTransaction invalid
            val members = try { GroupEnvelope.members(manifest) } catch (_: Exception) { return@withTransaction invalid }
            if (manifest.getString("groupId") != groupId || itemId != groupId ||
                manifest.getString("creator") != packet.sourceNodeId ||
                members.none { it.nodeId == localNode } ||
                members.none { it.nodeId == packet.sourceNodeId && it.publicKeyHex == packet.sourcePublicKey }) return@withTransaction invalid
            val canonical = GroupEnvelope.manifest(groupId, manifest.getString("name"), packet.sourceNodeId,
                manifest.getLong("createdAt"), members)
            if (group != null && group.manifest != canonical) return@withTransaction invalid
            for (member in members) {
                val knownKey = chats.getPeerByNodeId(member.nodeId)?.publicKeyHex
                if (knownKey != null && knownKey != member.publicKeyHex) return@withTransaction invalid
            }
            if (chats.admitIncomingIdentity(request, policy) != ConnectionAdmission.ALLOW) return@withTransaction invalid
            if (group == null) {
                dao.insertGroup(GroupEntity(groupId, manifest.getString("name"), packet.sourceNodeId,
                    manifest.getLong("createdAt"), canonical))
                dao.insertMembers(members)
            }
            return@withTransaction GroupReceiveResult(true)
        }
        if (group == null) return@withTransaction invalid
        val members = dao.members(groupId)
        if (members.none { it.nodeId == localNode && !it.left }) return@withTransaction invalid
        val sender = members.firstOrNull { it.nodeId == packet.sourceNodeId && it.publicKeyHex == packet.sourcePublicKey }
            ?: return@withTransaction invalid
        if (kind !in listOf(GroupEnvelope.MESSAGE, GroupEnvelope.LEAVE, GroupEnvelope.ADD) ||
            (sender.left && kind != GroupEnvelope.LEAVE)) return@withTransaction invalid
        // Validate an addition fully before admission, exactly like an invitation.
        val added = if (kind == GroupEnvelope.ADD) {
            addedMembers(envelope, group, members, sender, localNode) ?: return@withTransaction invalid
        } else emptyList()
        if (chats.admitIncomingIdentity(request, policy) != ConnectionAdmission.ALLOW) return@withTransaction invalid
        if (kind == GroupEnvelope.ADD) {
            dao.insertMembers(added)
            return@withTransaction GroupReceiveResult(true)
        }
        if (kind == GroupEnvelope.LEAVE) {
            dao.leaveMember(groupId, sender.nodeId)
            return@withTransaction GroupReceiveResult(true)
        }
        val text = envelope.optString("text")
        val time = envelope.optLong("time")
        if (text.isBlank() || text.length > GroupEnvelope.MAX_TEXT || time <= 0 ||
            time > System.currentTimeMillis() + 60_000) return@withTransaction invalid
        val message = GroupMessageEntity(itemId, groupId, sender.nodeId, sender.displayName, text, time, false, packet.messageId)
        if (dao.insertMessage(message) != -1L) return@withTransaction GroupReceiveResult(true, message)
        val old = dao.message(itemId) ?: return@withTransaction invalid
        if (old.fromMe || old.groupId != groupId || old.senderNodeId != sender.nodeId || old.text != text || old.timestamp != time)
            return@withTransaction invalid
        dao.updateReceipt(itemId, packet.messageId)
        GroupReceiveResult(true, wasRead = old.readLocally)
    }

    private suspend fun receiveRemoval(packet: MeshPacket, node: String, group: GroupEntity?, localNode: String,
        request: ConnectionRequestEntity, policy: ConnectionPolicy): Boolean {
        // Removed before our invitation arrived: nothing to undo, just acknowledge.
        if (group == null) return node == localNode &&
            chats.admitIncomingIdentity(request, policy) == ConnectionAdmission.ALLOW
        val members = dao.members(group.groupId)
        if (packet.sourceNodeId != group.creatorNodeId || node == group.creatorNodeId ||
            members.none { it.nodeId == packet.sourceNodeId && it.publicKeyHex == packet.sourcePublicKey && !it.left }) return false
        // An unknown person means their addition has not arrived yet; the creator retries this later.
        if (members.none { it.nodeId == node } || (group.left && node != localNode)) return false
        if (chats.admitIncomingIdentity(request, policy) != ConnectionAdmission.ALLOW) return false
        dao.leaveMember(group.groupId, node)
        if (node == localNode) dao.leaveGroup(group.groupId)
        return true
    }

    /**
     * Members this device does not know yet, or null if the update is not valid. Additions are merged,
     * so repeated or out-of-order updates are safe and never bring back someone who left.
     */
    private suspend fun addedMembers(envelope: JSONObject, group: GroupEntity, known: List<GroupMemberEntity>,
        sender: GroupMemberEntity, localNode: String): List<GroupMemberEntity>? {
        if (sender.nodeId != group.creatorNodeId) return null
        val manifest = envelope.optJSONObject("manifest") ?: return null
        val listed = try { GroupEnvelope.members(manifest) } catch (_: Exception) { return null }
        if (manifest.getString("groupId") != group.groupId || manifest.getString("creator") != group.creatorNodeId ||
            manifest.getString("name") != group.groupName || manifest.getLong("createdAt") != group.createdAt ||
            listed.none { it.nodeId == localNode }) return null
        for (member in listed) {
            val knownKey = known.firstOrNull { it.nodeId == member.nodeId }?.publicKeyHex
                ?: chats.getPeerByNodeId(member.nodeId)?.publicKeyHex
            if (knownKey != null && knownKey != member.publicKeyHex) return null
        }
        val now = System.currentTimeMillis()
        return listed.filter { member -> known.none { it.nodeId == member.nodeId } }.map { it.copy(joinedAt = now) }
    }

    /** The wire ID binds one logical operation to one intended recipient, never the whole group. */
    suspend fun receipt(packet: MeshPacket, status: String): Boolean = db.withTransaction {
        val attempt = dao.attemptByWire(packet.ackMessageId ?: return@withTransaction false) ?: return@withTransaction false
        val delivery = dao.delivery(attempt.groupId, attempt.itemId, attempt.recipientNodeId) ?: return@withTransaction false
        val member = dao.members(delivery.groupId).firstOrNull { it.nodeId == delivery.recipientNodeId } ?: return@withTransaction false
        if (packet.sourceNodeId != member.nodeId || packet.sourcePublicKey != member.publicKeyHex ||
            chats.getBlockedDevice(member.nodeId) != null ||
            (status == MESSAGE_STATUS_READ && delivery.kind != GroupEnvelope.MESSAGE)) return@withTransaction false
        dao.receipt(delivery.groupId, delivery.itemId, delivery.recipientNodeId, status)
        true
    }
}
