package dev.david.tessel.ui.screens

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.david.tessel.core.content.LobbyStatus
import dev.david.tessel.core.content.Looks
import dev.david.tessel.core.content.Upgrades
import dev.david.tessel.core.sim.DuelSetup
import dev.david.tessel.core.sim.Loadout
import dev.david.tessel.design.WHITE
import dev.david.tessel.design.mix
import dev.david.tessel.platform.game.LookArt
import dev.david.tessel.platform.game.PATH_UNIT
import dev.david.tessel.platform.net.Party
import dev.david.tessel.ui.components.BackButton
import dev.david.tessel.ui.components.Divider
import dev.david.tessel.ui.components.Group
import dev.david.tessel.ui.components.PrimaryButton
import dev.david.tessel.ui.components.SecondaryButton
import dev.david.tessel.ui.components.Text
import dev.david.tessel.ui.components.pressScale
import dev.david.tessel.ui.theme.Space
import dev.david.tessel.ui.theme.Theme
import dev.david.tessel.ui.theme.Type

/** A player's look, drawn the way the game draws it. */
@Composable
fun LookMark(look: Int, size: Dp, modifier: Modifier = Modifier) {
    val paints = remember { Paint(Paint.ANTI_ALIAS_FLAG) to Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
    Canvas(modifier.size(size)) {
        val shape = Looks.shape(look)
        val body = Looks.SWATCHES[Looks.fill(look)]
        val r = this.size.minDimension / 2f / 1.25f
        val k = r / PATH_UNIT
        drawIntoCanvas { cv ->
            val n = cv.nativeCanvas
            n.save()
            n.translate(center.x, center.y)
            n.scale(k, k)
            val (fill, line) = paints
            fill.color = body
            n.drawPath(LookArt.bodies[shape], fill)
            fill.color = mix(body, WHITE, 0.3f)
            n.drawPath(LookArt.facets[shape], fill)
            line.color = Looks.SWATCHES[Looks.outline(look)]
            line.strokeWidth = 0.16f * PATH_UNIT
            n.drawPath(LookArt.bodies[shape], line)
            n.restore()
        }
    }
}

fun statusLabel(status: Int) = when (status) {
    LobbyStatus.READY -> "Ready"
    LobbyStatus.CUSTOMIZING -> "Customizing"
    else -> "Not Ready"
}

/** One person in a lobby list: their look, name and where they are. */
@Composable
internal fun MemberRow(look: Int, name: String, label: String?, strong: Boolean = false) {
    val c = Theme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.x4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LookMark(look, 32.dp)
        Spacer(Modifier.width(Space.x3))
        Text(name, Type.body, c.ink, Modifier.weight(1f), maxLines = 1)
        if (label != null) Text(label, if (strong) Type.subhead.copy(fontWeight = FontWeight.SemiBold) else Type.subhead, if (strong) c.ink else c.ink3)
    }
}

/** This phone's own player in the lobby, with the way into Customize. */
@Composable
internal fun MyCharacter(name: String, look: Int, onCustomize: () -> Unit) {
    val c = Theme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).padding(Space.x4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LookMark(look, 64.dp)
        Spacer(Modifier.width(Space.x4))
        Column(Modifier.weight(1f)) {
            Text(name, Type.headline, c.ink, maxLines = 1)
            Text("How the others see you", Type.footnote, c.ink3)
        }
        SecondaryButton("Customize", onCustomize)
    }
}

/**
 * The appearance page: shape, fill and outline, and in a duel the loadout.
 * A combination someone else already has cannot be picked.
 */
@Composable
internal fun CustomizePage(party: Party, onLook: (Int) -> Unit, onLoadout: (upgrade: Int, level: Int) -> Unit, onDone: () -> Unit) {
    val c = Theme.colors
    val look = party.myLook
    val taken = party.takenByOthers
    fun free(candidate: Int) = candidate !in taken
    Column(Modifier.fillMaxSize().background(c.ground).windowInsetsPadding(WindowInsets.displayCutout)) {
        Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.x4)) {
            BackButton("Lobby", onDone, Modifier.align(Alignment.CenterStart))
            Text("Customize", Type.headline, c.ink, Modifier.align(Alignment.Center))
        }
        Box(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.x6, vertical = Space.x2),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { LookMark(look, 112.dp) }
                Spacer(Modifier.height(Space.x5))

                Label("Shape")
                Row(horizontalArrangement = Arrangement.spacedBy(Space.x2)) {
                    for (s in Looks.SHAPES.indices) {
                        val candidate = Looks.pack(s, Looks.fill(look), Looks.outline(look))
                        Tile(Looks.SHAPES[s], selected = Looks.shape(look) == s, enabled = free(candidate), Modifier.weight(1f), { onLook(candidate) }) {
                            LookMark(candidate, 44.dp)
                        }
                    }
                }
                Spacer(Modifier.height(Space.x5))

                Label("Fill")
                Swatches(Looks.fill(look), { f -> free(Looks.pack(Looks.shape(look), f, Looks.outline(look))) }) { f ->
                    onLook(Looks.pack(Looks.shape(look), f, Looks.outline(look)))
                }
                Spacer(Modifier.height(Space.x5))

                Label("Outline")
                Swatches(Looks.outline(look), { o -> free(Looks.pack(Looks.shape(look), Looks.fill(look), o)) }) { o ->
                    onLook(Looks.pack(Looks.shape(look), Looks.fill(look), o))
                }
                Text("Dimmed colors would match someone else exactly.", Type.footnote, c.ink3, Modifier.padding(start = Space.x1, top = Space.x2))

                if (party.duel) {
                    Spacer(Modifier.height(Space.x6))
                    Loadouts(party, onLoadout)
                }
                Spacer(Modifier.height(Space.x6))
                PrimaryButton("Done", onDone, Modifier.fillMaxWidth())
                Spacer(Modifier.height(Space.x6))
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, Type.footnote.copy(fontWeight = FontWeight.SemiBold), Theme.colors.ink2, Modifier.padding(start = Space.x1, bottom = Space.x2))
}

@Composable
private fun Tile(name: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = Theme.colors
    val source = remember { MutableInteractionSource() }
    Column(
        modifier
            .pressScale(source, enabled)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) c.raised else c.surface)
            .border(2.dp, if (selected) c.ink else Color.Transparent, RoundedCornerShape(14.dp))
            .clickable(source, indication = null, enabled = enabled && !selected, role = Role.RadioButton, onClick = onClick)
            .alpha(if (enabled || selected) 1f else 0.35f)
            .padding(vertical = Space.x3),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content()
        Spacer(Modifier.height(Space.x1))
        Text(name, Type.footnote, if (selected) c.ink else c.ink2, maxLines = 1)
    }
}

/** Twelve colors in two rows. */
@Composable
private fun Swatches(selected: Int, allowed: (Int) -> Boolean, onPick: (Int) -> Unit) {
    val c = Theme.colors
    val perRow = Looks.SWATCHES.size / 2
    Column(verticalArrangement = Arrangement.spacedBy(Space.x2)) {
        for (row in 0 until 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.x2)) {
                for (k in row * perRow until (row + 1) * perRow) {
                    val ok = allowed(k)
                    val isOn = selected == k
                    val source = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .pressScale(source, ok)
                            .semantics { contentDescription = Looks.SWATCH_NAMES[k] }
                            .clickable(source, indication = null, enabled = ok && !isOn, role = Role.RadioButton) { onPick(k) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .border(2.dp, if (isOn) c.ink else Color.Transparent, CircleShape)
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(Color(Looks.SWATCHES[k]))
                                .border(1.dp, c.line, CircleShape)
                                .alpha(if (ok || isOn) 1f else 0.25f),
                        )
                    }
                }
            }
        }
    }
}

/** The duel loadout: levels of each upgrade that counts between players, within the host's budget. */
@Composable
private fun Loadouts(party: Party, onLoadout: (Int, Int) -> Unit) {
    val c = Theme.colors
    val budget = party.budgetPoints
    val levels = party.myLoadout.toIntArray()
    val left = Loadout.left(levels, budget)
    val footer = if (budget == DuelSetup.UNLIMITED) "No limit in this duel." else "The host gave everyone $budget points. Each level costs one."
    Group("Duel Loadout", footer = footer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.x4, vertical = Space.x3), verticalAlignment = Alignment.CenterVertically) {
            Text("Points left", Type.body, c.ink, Modifier.weight(1f))
            Text(if (budget == DuelSetup.UNLIMITED) "Any" else "$left", Type.headline.merge(Type.numbers), c.ink)
        }
        for (u in Loadout.UPGRADES) {
            val def = Upgrades.of(u)
            val level = levels[u]
            Divider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.x4, vertical = Space.x2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(def.name, Type.body, c.ink)
                    Text(def.blurb, Type.footnote, c.ink3, maxLines = 1)
                }
                Nudge("-1") { onLoadout(u, level - 1) }
                Text("$level", Type.headline.merge(Type.numbers), if (level > 0) c.ink else c.ink3, Modifier.width(44.dp), align = TextAlign.Center)
                Nudge("+1") { onLoadout(u, level + 1) }
            }
        }
    }
}
