# DropdownOverlay

[Documentation](../README.md) › [Overlays](README.md)

`me.piitex.engine.ui.overlays.DropdownOverlay<T>` is a closed box showing the current choice. Clicking it opens
a floating list of `T` items above everything else, the same role as JavaFX's `ComboBox`/`ChoiceBox`.

```java
DropdownOverlay<String> country = new DropdownOverlay<>(200, 28);
country.setPlaceholder("Country...");
for (String c : new String[]{"Canada", "France", "Germany", "Japan"}) {
    country.addItem(c);
}
country.onSelect(c -> System.out.println("Selected: " + c));
layout.addElement(country);
```

For a box the user can also type into, with suggestions that narrow as they type, see [`ComboBoxOverlay`](combo-box-overlay.md).

The list is shown through `Window.showPopup`, so it paints over sibling elements and containers, is **not clipped**
by a parent [`ScrollContainer`](../containers/scroll-container.md), and closes on an outside click or Escape. It follows the
dropdown if the dropdown moves while open, and closes if the dropdown is removed, disabled or scrolled out of view.

The constructor is `DropdownOverlay(double width, double height)`. The height is also the height of each row in the open list.
The list opens 4 points below the box, with 5 points of padding round its rows.

## Items and selection

```java
dropdown.addItem("One");
dropdown.setItems(List.of("A", "B", "C")); // replaces everything and clears the selection

List<String> items = dropdown.getItems(); // unmodifiable view

dropdown.setSelected("B"); // silent; unknown value or null clears the selection
dropdown.setSelectedIndex(2); // silent; out of range clears it
String chosen = dropdown.getSelected(); // or null
int index = dropdown.getSelectedIndex();
```

`setSelected`, `setSelectedIndex` and `setItems` never fire `onSelect`. Only the **user** choosing an item does.

```java
dropdown.onSelect(item -> System.out.println(item)); // click OR keyboard choice
```

## Items that are not strings

`DropdownOverlay` is generic. Give it a label provider that turns each item into text (the default is
`String.valueOf`).

```java
public record Language(String code, String name) {}
```

```java
DropdownOverlay<Language> lang = new DropdownOverlay<>(220, 28);
lang.setLabelProvider(Language::name);
lang.addItem(new Language("en", "English"));
lang.addItem(new Language("fr", "Français"));
lang.onSelect(l -> System.out.println("code = " + l.code()));
```

## Options

```java
dropdown.setPlaceholder("Pick one..."); // shown while nothing is selected
dropdown.setMaxVisibleRows(6); // rows before the list scrolls (default 8)
dropdown.setFontSize(16f);
dropdown.setTextColor(Color.BLUE); // pins the text color; any paint, so a gradient works
```

If there is not enough room below, the list opens **upward**.

## Opening and closing from code

```java
dropdown.open(); // no-op with no items or no window
dropdown.close();
dropdown.toggleOpen();
boolean open = dropdown.isOpen();
```

## Keyboard

The dropdown is [`Focusable`](../input/input-and-focus.md#keyboard-focus) and a Tab stop.

| Key (while focused) | Effect |
|---|---|
| Enter / Space | Opens or closes the list |
| Up / Down | Moves the selection by one (fires `onSelect`) |

When the list has more items than `maxVisibleRows`, a scrollbar appears along its right edge. The mouse wheel
scrolls the list, the thumb can be dragged, and a press on the track jumps there. Rows stop short of the bar, so a
press on it never picks a row.

## Look

The box uses the text-field theme tokens, and the open list reuses the dropdown's own styling. The list has rounded
rows, a [soft shadow](../styling/styling.md#shadows) and the same short fade as a [menu](../input/menus.md#look). The
selected row is tinted with the theme selection color and ticked in the accent color. The list is rounded by the
theme's popup corner radius (or the box's, if larger); a dropdown with a corner radius of 0 keeps a square list. The background, hover and border colors may be a [`Color`](../styling/colors-and-paints.md#color) or a gradient.

```java
dropdown.getStyling().setBackgroundColor(new Color(0.12f, 0.12f, 0.14f, 1f));
dropdown.getStyling().setCornerRadius(6f);
```

The list's scrollbar follows the theme's scroll colors. Restyle it through `getScrollBarStyle()`, the same
[`ScrollBarStyle`](../containers/scroll-container.md#scrollbar-style) a `ScrollContainer` uses:

```java
dropdown.getScrollBarStyle().setThickness(6f);
dropdown.getScrollBarStyle().setTrackColor(null); // thumb only
```

`onMouseClick` is safe to use on a dropdown: the click that toggles the list is handled apart from it, and your listener
runs after.

## Method reference

| Group | Methods |
|---|---|
| Items | `addItem`, `setItems`, `getItems` |
| Selection | `getSelected`, `getSelectedIndex`, `setSelected`, `setSelectedIndex`, `onSelect` |
| Display | `setLabelProvider`, `setPlaceholder`, `setMaxVisibleRows`, `setFontSize`, `getTextColor/setTextColor` |
| List | `isOpen`, `open`, `close`, `toggleOpen` |
| Scrollbar | `getScrollBarStyle`, `setScrollBarStyle` |
