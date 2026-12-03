package me.piitex.engine.ui.text;

import me.piitex.engine.utils.flags.GeneratedClass;

/**
 * The check box of a task list item, as a {@link FormattedBlock} carries it.
 * <p>
 * {@code sourceIndex} lets {@link me.piitex.engine.ui.overlays.FormattedTextOverlay} keep its source in step when the
 * box is clicked: it is where in the parsed source the one character is that reads {@code 'x'} for a ticked box and a
 * space for an empty one, such as the one between the brackets of {@code - [ ]}.
 *
 * @param checked     whether the box is ticked
 * @param sourceIndex the index in the source of the character that says so, or -1 if the source has no such character
 */
@GeneratedClass(prompter = "piitex", model = "Claude Sonnet 5.5", reviewed = false)
public record TaskBox(boolean checked, int sourceIndex) {
}
