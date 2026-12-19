"""Detect the playback badge in 1280x720 TV screenshots, including older APKs."""

# Top left of the 84x62 gold rectangle, newest first. The two glyphs stay
# fixed relative to the rectangle as the label and help text change.
BADGES = ((402, 52), (56, 596))


def is_gold(pic, x, y):
    r, g, b = pic.getpixel((x, y))[:3]
    return r > 247 and 202 < g < 217 and 88 < b < 111


def channel(pic):
    """Return '01', '02', 'other' or None. The guide highlight isn't a badge."""
    if pic.size != (1280, 720):
        raise ValueError(f'Expected 1280x720, got {pic.size}')
    for left, top in BADGES:
        if not all(is_gold(pic, left + x, top + y)
                   for x in (10, 72) for y in (12, 35, 48)):
            continue

        def ink(x, y):
            return pic.getpixel((left + x, top + y))[0] < 120

        # Reject a solid gold patch, e.g. a highlight or a programme graphic.
        if not any(ink(x, y) for y in (21, 29, 37) for x in range(23, 62, 3)):
            continue
        # Both sides of the zero continue below its centre (unlike 51/52).
        if not (ink(25, 29) and ink(37, 29) and ink(25, 33)
                and ink(31, 18) and ink(31, 41) and not ink(31, 29)):
            return 'other'
        if ink(53, 25) and ink(53, 36) and not ink(46, 40) and not ink(59, 40):
            return '01'
        # A 2 has a wide base and an open lower right side (unlike 08).
        if (ink(58, 23) and ink(48, 36) and ink(46, 40) and ink(59, 40)
                and not ink(58, 35)):
            return '02'
        return 'other'
    return None


def badge(pic):
    return channel(pic) is not None
