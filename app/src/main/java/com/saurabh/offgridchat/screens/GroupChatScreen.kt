package com.saurabh.offgridchat.screens

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.saurabh.offgridchat.tools.PeerReachability
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.saurabh.offgridchat.database.GroupDeliveryEntity
import com.saurabh.offgridchat.database.GroupEntity
import com.saurabh.offgridchat.database.GroupMemberEntity
import com.saurabh.offgridchat.database.GroupMessageEntity
import com.saurabh.offgridchat.database.MESSAGE_STATUS_DELIVERED
import com.saurabh.offgridchat.database.MESSAGE_STATUS_READ
import com.saurabh.offgridchat.database.MESSAGE_STATUS_SENT
import com.saurabh.offgridchat.database.MESSAGE_STATUS_SENDING
import com.saurabh.offgridchat.database.MESSAGE_STATUS_FAILED
import com.saurabh.offgridchat.ui.theme.LocalDarkTheme
import com.saurabh.offgridchat.ui.theme.LocalOgAccent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle
import com.saurabh.offgridchat.protocol.GroupEnvelope
import com.saurabh.offgridchat.tools.formatTime
import com.saurabh.offgridchat.ui.components.*
import com.saurabh.offgridchat.ui.theme.LocalOgColors
import com.saurabh.offgridchat.viewmodel.BluetoothViewModel
import com.saurabh.offgridchat.viewmodel.GroupViewModel

internal fun PeerReachability?.label() = when (this) {
    PeerReachability.DIRECT -> "Connected"
    PeerReachability.MESH -> "Reachable via mesh"
    PeerReachability.AUTHENTICATING -> "Connecting…"
    else -> "Currently unreachable"
}

/** True when "Retry" can still do something; deliveries to people who are gone can never be sent. */
internal fun hasRetryableDeliveries(
    group: GroupEntity?, members: List<GroupMemberEntity>, deliveries: List<GroupDeliveryEntity>
): Boolean = group != null && deliveries.any { delivery ->
    delivery.status !in listOf(MESSAGE_STATUS_DELIVERED, MESSAGE_STATUS_READ) &&
            (!group.left || delivery.kind == GroupEnvelope.LEAVE) &&
            (delivery.kind == GroupEnvelope.REMOVE ||
                    members.any { it.nodeId == delivery.recipientNodeId && !it.left })
}

/** Selectable people, shared by the create-group and add-members dialogs. */
private fun LazyListScope.memberPicker(
    peers: List<GroupMemberEntity>,
    selected: Set<String>,
    limit: Int,
    enabled: Boolean,
    reachability: Map<String, PeerReachability>,
    onSelectedChange: (Set<String>) -> Unit
) {
    items(peers, key = { it.nodeId }) { peer ->
        val colors = LocalOgColors.current
        val checked = peer.nodeId in selected
        val selectable = enabled && (checked || selected.size < limit)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .toggleable(
                    value = checked,
                    enabled = selectable,
                    role = Role.Checkbox,
                    onValueChange = { want ->
                        onSelectedChange(if (want) selected + peer.nodeId else selected - peer.nodeId)
                    })
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OgAvatar(peer.displayName, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    peer.displayName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold
                )
                Text(reachability[peer.nodeId].label(), fontSize = 12.sp, color = colors.textMuted)
            }
            Checkbox(checked, onCheckedChange = null, enabled = selectable)
        }
    }
}

@Composable
fun CreateGroupDialog(
    vm: GroupViewModel, onDismiss: () -> Unit, onCreated: (String) -> Unit,
    bt: BluetoothViewModel = hiltViewModel()
) {
    val peers by vm.eligible.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val reachability by bt.reachability.collectAsStateWithLifecycle()
    val colors = LocalOgColors.current
    var name by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(Unit) { vm.loadEligible() }
    GlassDialog(
        title = "Create group",
        onDismissRequest = { if (!busy) onDismiss() },
        dismissOnClickOutside = false, // Don't lose a half-filled form to a stray tap.
        buttons = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
            TextButton(
                enabled = !busy && name.isNotBlank() && selected.isNotEmpty(),
                onClick = { vm.create(name, selected, onCreated) }
            ) { Text("Create group") }
        }
    ) {
        // The form can scroll too when the keyboard leaves very little height.
        LazyColumn(
            Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 80) name = it },
                    label = { Text("Group name") },
                    placeholder = { Text("Enter group name…") },
                    singleLine = true,
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                Text("Select members", fontWeight = FontWeight.SemiBold)
                Text(
                    "Up to ${GroupEnvelope.MAX_MEMBERS - 1} peers. Unreachable invitations can be retried.",
                    fontSize = 12.sp, color = colors.textMuted
                )
            }
            memberPicker(peers, selected, GroupEnvelope.MAX_MEMBERS - 1, !busy, reachability) { selected = it }
            if (peers.isEmpty() && !busy) item {
                Text(
                    "No eligible peers. Connect to peers or wait for mesh announcements first.",
                    color = colors.textMuted
                )
            }
            error?.let { message -> item { Text(message, color = colors.danger) } }
        }
        Spacer(Modifier.height(8.dp))
        Text("${selected.size} members selected", fontSize = 12.sp, color = colors.textMuted)
    }
}

@Composable
internal fun AddMembersDialog(
    vm: GroupViewModel, groupId: String, members: List<GroupMemberEntity>,
    reachability: Map<String, PeerReachability>, onDismiss: () -> Unit
) {
    val eligible by vm.eligible.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val colors = LocalOgColors.current
    var selected by remember { mutableStateOf(setOf<String>()) }
    // People who left or were removed stay excluded: their device keeps rejecting this group.
    val peers = eligible.filter { peer -> members.none { it.nodeId == peer.nodeId } }
    val freeSlots = (GroupEnvelope.MAX_MEMBERS - members.count { !it.left }).coerceAtLeast(0)
    LaunchedEffect(Unit) { vm.loadEligible() }
    GlassDialog(
        title = "Add members",
        onDismissRequest = { if (!busy) onDismiss() },
        buttons = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
            TextButton(
                enabled = !busy && selected.isNotEmpty(),
                onClick = { vm.addMembers(groupId, selected, onDismiss) }
            ) { Text("Add") }
        }
    ) {
        LazyColumn(
            Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(
                    if (freeSlots == 0) "This group is full."
                    else "You can add up to $freeSlots more. They will see only new messages.",
                    fontSize = 12.sp, color = colors.textMuted
                )
            }
            memberPicker(peers, selected, freeSlots, !busy, reachability) { selected = it }
            if (peers.isEmpty() && !busy) item {
                Text("No one else to add. Connect to a new device first.", color = colors.textMuted)
            }
            error?.let { message -> item { Text(message, color = colors.danger) } }
        }
        Spacer(Modifier.height(8.dp))
        Text("${selected.size} selected", fontSize = 12.sp, color = colors.textMuted)
    }
}

@Composable
fun GroupChatScreen(
    groupId: String, onBack: () -> Unit, onOpenInfo: () -> Unit,
    vm: GroupViewModel = hiltViewModel()
) {
    val colors = LocalOgColors.current
    val accent = LocalOgAccent.current
    val groups by vm.groups.collectAsStateWithLifecycle()
    val group = groups.firstOrNull { it.groupId == groupId }
    val members by vm.members.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val deliveries by vm.deliveries.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val textState = remember(groupId) { TextFieldState() }
    val text = textState.text.toString()
    val listState = rememberLazyListState()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val groupName = group?.groupName ?: "Group"
    val active = group != null && !group.left
    LaunchedEffect(groupId) { vm.open(groupId) }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(
            messages.lastIndex
        )
    }
    // Read receipts only for messages actually visible in the foreground group conversation.
    // Messages completely hidden behind the glass header or input don't count as visible.
    val visibleIds by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val end = info.viewportEndOffset - info.afterContentPadding
            info.visibleItemsInfo.filter { it.offset < end && it.offset + it.size > 0 }
                .mapNotNull { it.key as? String }.toSet()
        }
    }
    LaunchedEffect(messages, visibleIds, lifecycleState) {
        if (!lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        messages.filter { !it.fromMe && !it.readLocally && it.messageId in visibleIds }
            .forEach { vm.read(groupId, it.messageId) }
    }
    GlassChatScaffold(
        header = { backdrop ->
            Column {
                GlassSurface(
                    backdrop,
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    radius = 22.dp
                ) {
                    Row(
                        Modifier
                            .clickable(onClickLabel = "Group info", onClick = onOpenInfo)
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircleBackButton(onBack)
                        OgAvatar(groupName, size = 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                groupName,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (active) colors.ok else colors.warn)
                                )
                                Text(
                                    if (group?.left == true) "You're no longer in this group"
                                    else "${members.count { !it.left }} members • Encrypted",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (active) colors.ok else colors.textMuted,
                                    maxLines = 1
                                )
                            }
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.fill)
                                .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                                .clickable(onClick = onOpenInfo)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Filled.Group,
                                contentDescription = "Group info",
                                tint = accent.a1,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (hasRetryableDeliveries(group, members, deliveries)) {
                    HeaderPill(backdrop, "Retry pending / unconfirmed deliveries", colors.text) { vm.retry(groupId) }
                }
                error?.let { HeaderPill(backdrop, it, colors.danger) }
            }
        },
        input = { backdrop ->
            GlassChatInput(
                backdrop = backdrop,
                state = textState,
                placeholder = "Group message…",
                maxLength = GroupEnvelope.MAX_TEXT,
                enabled = active,
                canSend = active && text.isNotBlank() && !busy,
                onSend = { vm.send(groupId, text) { textState.clearText() } },
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4)
            )
        }
    ) { bars ->
        if (messages.isEmpty()) Box(
            Modifier
                .fillMaxSize()
                .padding(bars)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassCard(Modifier.fillMaxWidth(), radius = 24.dp) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OgAvatar(groupName, size = 56.dp)
                    Text(
                        "Say Hello to $groupName 👋",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.text,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "Messages are encrypted for each member, and delivery is tracked per member.",
                        fontSize = 13.sp,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = bars.calculateTopPadding() + 10.dp,
                bottom = bars.calculateBottomPadding() + 10.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(messages, key = { it.messageId }) { message ->
                val states = deliveries.filter {
                    it.itemId == message.messageId && it.kind == GroupEnvelope.MESSAGE
                }
                // Keep unreachable recipients in the aggregate; partial delivery is not complete.
                val status = when {
                    states.isNotEmpty() && states.all { it.status == "READ" } -> MESSAGE_STATUS_READ
                    states.isNotEmpty() && states.all {
                        it.status in listOf(
                            "DELIVERED",
                            "READ"
                        )
                    } -> MESSAGE_STATUS_DELIVERED

                    states.any {
                        it.status in listOf(
                            "SENT",
                            "DELIVERED",
                            "READ"
                        )
                    } -> MESSAGE_STATUS_SENT

                    states.isNotEmpty() && states.all { it.status == "FAILED" } -> MESSAGE_STATUS_FAILED
                    else -> MESSAGE_STATUS_SENDING
                }
                GroupMessageBubble(message, status)
            }
        }
    }
}

/** Small glass notice under the group header. */
@Composable
private fun HeaderPill(backdrop: GlassBackdrop, text: String, color: Color, onClick: (() -> Unit)? = null) {
    GlassSurface(
        backdrop,
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        radius = 16.dp
    ) {
        Text(
            text,
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun GroupMessageBubble(message: GroupMessageEntity, status: String) {
    val colors = LocalOgColors.current
    val accent = LocalOgAccent.current
    val isDark = LocalDarkTheme.current
    val shape = RoundedCornerShape(
        topStart = 20.dp, topEnd = 20.dp,
        bottomStart = if (message.fromMe) 20.dp else 4.dp,
        bottomEnd = if (message.fromMe) 4.dp else 20.dp
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .align(if (message.fromMe) Alignment.CenterEnd else Alignment.CenterStart)
                .widthIn(max = maxWidth * 0.8f)
                .clip(shape)
                .background(if (message.fromMe) accent.gradient else SolidColor(if (isDark) colors.glass else colors.pill))
                .border(1.dp, if (message.fromMe) Color.Transparent else colors.border, shape)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (!message.fromMe) {
                Text(
                    message.senderName, color = colors.text, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                message.text, color = if (message.fromMe) accent.on else colors.text,
                fontSize = 15.sp, lineHeight = 20.sp
            )
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    formatTime(message.timestamp), fontSize = 11.sp,
                    color = if (message.fromMe) accent.on.copy(alpha = 0.75f) else colors.textMuted
                )
                if (message.fromMe) MessageDeliveryStatus(status)
            }
        }
    }
}