"""Share channel numbering between the source checks and TV measurements."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'tools'))
from check_streams import station_rows


def command(previous, target, numbers):
    """Use a D-pad key whenever the two stations are neighbours in the guide."""
    if target not in numbers:
        raise ValueError(f'No such station: {target}')
    if previous is not None:
        i = numbers.index(previous)
        if target == numbers[(i+1) % len(numbers)]:
            return 'input keyevent KEYCODE_DPAD_DOWN'
        if target == numbers[i-1]:
            return 'input keyevent KEYCODE_DPAD_UP'
    # Two digits, including a leading zero, skip the single-digit countdown.
    return 'input keyevent ' + ' '.join('KEYCODE_' + d for d in f'{target:02}')
