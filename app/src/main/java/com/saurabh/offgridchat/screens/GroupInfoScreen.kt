package com.saurabh.offgridchat.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.saurabh.offgridchat.database.GroupMemberEntity
import com.saurabh.offgridchat.protocol.GroupEnvelope
import com.saurabh.offgridchat.ui.components.*
import com.saurabh.offgridchat.ui.theme.LocalOgAccent
import com.saurabh.offgridchat.ui.theme.LocalOgColors
import com.saurabh.offgridchat.viewmodel.BluetoothViewModel
import com.saurabh.offgridchat.viewmodel.GroupViewModel

/** Group icon, name, members, and the add / leave / delete actions. */
@Composable
fun GroupInfoScreen(
    groupId: String,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    vm: GroupViewModel = hiltViewModel(),
    bt: BluetoothViewModel = hiltViewModel()
) {
    val colors = LocalOgColors.current
    val accent = LocalOgAccent.current
    val groups by vm.groups.collectAsStateWithLifecycle()
    val group = groups.firstOrNull { it.groupId == groupId }
    val members by vm.members.collectAsStateWithLifecycle()
    val deliveries by vm.deliveries.collectAsStateWithLifecycle()
    val reachability by bt.reachability.collectAsStateWithLifecycle()
    val blocked by bt.blockedDevices.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var showAddMembers by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<GroupMemberEntity?>(null) }
    val localNode = remember { vm.localNode }
    val startCall = rememberCallStarter()
    val groupName = group?.groupName ?: "Group"
    val active = group != null && !group.left
    val isCreator = group?.creatorNodeId == localNode
    val memberCount = members.count { !it.left }
    // You first, then the creator, then everyone else; people who left go last.
    val sortedMembers = remember(members, group?.creatorNodeId, localNode) {
        members.sortedWith(
            compareBy(
                { it.left },
                { it.nodeId != localNode },
                { it.nodeId != group?.creatorNodeId },
                { it.displayName.lowercase() })
        )
    }
    LaunchedEffect(groupId) { vm.open(groupId) }

    GlassChatScaffold(
        header = { backdrop ->
            GlassSurface(
                backdrop,
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                radius = 22.dp
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircleBackButton(onBack)
                    Text(
                        "Group info",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
            }
        },
        input = { } // No message box here; the scaffold still reserves the navigation bar space.
    ) { bars ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = bars.calculateTopPadding() + 8.dp,
                bottom = bars.calculateBottomPadding() + 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "summary") {
                GlassCard(Modifier.fillMaxWidth(), radius = 24.dp) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OgAvatar(groupName, size = 92.dp)
                        Text(
                            groupName,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.text,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            if (group?.left == true) "You're no longer in this group" else "Group • $memberCount members",
                            fontSize = 13.sp,
                            color = colors.textMuted
                        )
                    }
                }
            }
            if (hasRetryableDeliveries(group, members, deliveries)) item(key = "retry") {
                ActionRow(
                    Icons.Filled.Refresh,
                    "Retry pending / unconfirmed deliveries",
                    accent.a1,
                    colors.text
                ) {
                    vm.retry(groupId)
                }
            }
            error?.let { message ->
                item(key = "error") {
                    Text(
                        message,
                        color = colors.danger,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                }
            }

            item(key = "members-title") { SectionLabel("$memberCount members") }
            if (active && isCreator) item(key = "add") {
                ActionRow(
                    Icons.Filled.PersonAdd,
                    "Add members",
                    accent.a1,
                    colors.text,
                    enabled = !busy
                ) {
                    vm.clearError(); showAddMembers = true
                }
            } else if (active) item(key = "add-note") {
                Text(
                    "Only the person who created this group can add members.",
                    fontSize = 12.sp, color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
            items(sortedMembers, key = { "member:${it.nodeId}" }) { member ->
                val invitation =
                    deliveries.firstOrNull { it.kind == GroupEnvelope.INVITE && it.recipientNodeId == member.nodeId }
                val status = when {
                    member.left -> "No longer in this group"
                    blocked.any { it.nodeId == member.nodeId } -> "Blocked"
                    member.nodeId == localNode -> "This device"
                    else -> reachability[member.nodeId].label()
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OgAvatar(member.displayName, size = 42.dp, muted = member.left)
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (member.nodeId == localNode) "You" else member.displayName,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                status + (invitation?.let { " • Invitation: ${it.status.lowercase()}" }
                                    ?: ""),
                                fontSize = 12.sp, color = colors.textMuted
                            )
                            Text(member.nodeId, fontSize = 10.sp, color = colors.textMuted)
                        }
                        if (member.nodeId != localNode && !member.left && blocked.none { it.nodeId == member.nodeId })
                            CallIconButton(member.displayName) { startCall(member.nodeId, member.displayName) }
                        if (member.nodeId == group?.creatorNodeId) Text(
                            "Creator",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accent.a1
                        ) else if (active && isCreator && !member.left) GlassButton(
                            text = "Remove",
                            danger = true
                        ) {
                            vm.clearError(); confirmRemove = member
                        }
                    }
                }
            }

            if (group != null) {
                item(key = "actions-gap") { Spacer(Modifier.height(8.dp)) }
                if (active) item(key = "leave") {
                    ActionRow(
                        Icons.AutoMirrored.Filled.ExitToApp, "Leave group",
                        colors.danger, colors.danger, enabled = !busy
                    ) { confirmLeave = true }
                }
                item(key = "delete") {
                    ActionRow(
                        Icons.Filled.Delete,
                        "Delete group",
                        colors.danger,
                        colors.danger,
                        enabled = !busy
                    ) {
                        confirmDelete = true
                    }
                }
            }
        }
    }

    if (showAddMembers) AddMembersDialog(vm, groupId, members, reachability) {
        vm.clearError(); showAddMembers = false
    }
    confirmRemove?.let { member ->
        GlassDialog(
            title = "Remove ${member.displayName}?",
            onDismissRequest = { confirmRemove = null },
            buttons = {
                TextButton(onClick = { confirmRemove = null }) { Text("Cancel") }
                TextButton(enabled = !busy, onClick = {
                    vm.removeMember(groupId, member.nodeId); confirmRemove = null
                }) { Text("Remove", color = colors.danger) }
            }
        ) {
            Text("They will stop getting new group messages but keep the old ones. Members who are unreachable now learn about this when you retry. You can't add this person to this group again.")
        }
    }
    if (confirmLeave) GlassDialog(
        title = "Leave group?",
        onDismissRequest = { confirmLeave = false },
        buttons = {
            TextButton(onClick = { confirmLeave = false }) { Text("Cancel") }
            TextButton(onClick = { vm.leave(groupId); confirmLeave = false }) {
                Text("Leave", color = colors.danger)
            }
        }
    ) {
        Text("Your history stays on this phone. You will stop accepting group messages. Unreachable members may not receive the leave notice until you retry it.")
    }
    if (confirmDelete) GlassDialog(
        title = "Delete group?",
        onDismissRequest = { confirmDelete = false },
        buttons = {
            TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            TextButton(onClick = { confirmDelete = false; vm.delete(groupId, onDeleted) }) {
                Text("Delete", color = colors.danger)
            }
        }
    ) {
        Text(
            if (active) "You will leave this group, and its messages will be deleted from this phone. Other members keep the group. Members who are unreachable right now will not be told that you left. This can't be undone."
            else "This group and its messages will be deleted from this phone. Other members keep the group. This can't be undone."
        )
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    text: String,
    iconColor: Color,
    textColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    GlassCard(Modifier.fillMaxWidth(), onClick = if (enabled) onClick else null) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = textColor)
        }
    }
}
