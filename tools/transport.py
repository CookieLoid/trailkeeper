"""Pictures for stops and stations. Elevate draws them all as a plain dot, so here each gets the shape of what stops there."""
SHAPES = {  # the shape in ink, lines in ink, details in white
 'pt_bus': ('M6.5 3 H17.5 Q19.5 3 19.5 5 V18.5 H4.5 V5 Q4.5 3 6.5 3 Z', 'M7 19 V21 M17 19 V21 M2.5 8 V11 M21.5 8 V11', '<path d="M7 6 H17 V12 H7 Z"/><circle cx="8" cy="15.5" r="1.3"/><circle cx="16" cy="15.5" r="1.3"/>'),
 'pt_bus_station': ('M4.5 8 H19.5 V17.5 H4.5 Z M5.9 18 A2 2 0 1 0 9.9 18 A2 2 0 1 0 5.9 18 Z M14.1 18 A2 2 0 1 0 18.1 18 A2 2 0 1 0 14.1 18 Z', 'M1 3.5 H23 M2 3.5 V21 M22 3.5 V21', '<path d="M6.5 10 H9.5 V13.5 H6.5 Z M10.7 10 H13.7 V13.5 H10.7 Z M14.9 10 H17.9 V13.5 H14.9 Z"/>'),
 'pt_rail': ('M8 2 H16 Q19 2 19 5.5 V16 H5 V5.5 Q5 2 8 2 Z', 'M8 16 L4.5 22 M16 16 L19.5 22 M6.3 19.2 H17.7', '<path d="M7.5 5 H16.5 V10 H7.5 Z"/><circle cx="12" cy="13" r="1.5"/>'),
 'pt_tram': ('M8 6.5 H16 Q17.5 6.5 17.5 8 V19 H6.5 V8 Q6.5 6.5 8 6.5 Z', 'M12 6.5 L9.5 4 L12 1.5 L14.5 4 Z M6.5 1.5 H17.5 M5 22 H19', '<path d="M8.7 9 H15.3 V13.5 H8.7 Z"/><circle cx="9.5" cy="16.3" r="1.1"/><circle cx="14.5" cy="16.3" r="1.1"/>'),
 'pt_subway': ('M5 3 H19 Q21 3 21 5 V19 Q21 21 19 21 H5 Q3 21 3 19 V5 Q3 3 5 3 Z', '', '<path d="M7.3 17 V7.5 L12 13.5 L16.7 7.5 V17" fill="none" stroke="#ffffff" stroke-width="2.3" stroke-linejoin="round" stroke-linecap="round"/>'),
 'pt_subway_entrance': ('M6 1.5 H18 Q19 1.5 19 2.5 V14 Q19 15 18 15 H6 Q5 15 5 14 V2.5 Q5 1.5 6 1.5 Z M7 17.5 H17 L12 22.5 Z', '', '<path d="M8.3 12 V4.8 L12 9.3 L15.7 4.8 V12" fill="none" stroke="#ffffff" stroke-width="1.9" stroke-linejoin="round" stroke-linecap="round"/>'),
 'pt_rail_entrance': ('M5 3 H19 V21 H5 Z', '', '<path d="M1.5 12 H14 M10 8 L14 12 L10 16" fill="none" stroke="#ffffff" stroke-width="2.3" stroke-linejoin="round" stroke-linecap="round"/>'),
 'pt_ferry': ('M2.5 13.5 H21.5 L18.5 18.5 H5.5 Z M6.5 13 V8.5 H17.5 V13 Z M11 8 V4 H14 V8 Z', 'M2 21.5 Q4.5 19.8 7 21.5 T12 21.5 T17 21.5 T22 21.5', '<path d="M8.3 10 H10.3 V12 H8.3 Z M11 10 H13 V12 H11 Z M13.7 10 H15.7 V12 H13.7 Z"/>'),
}
SHAPES['pt_rail_lz'] = SHAPES['pt_rail']
def stop(i, colour):
    shape, lines, white = SHAPES[i]
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="48" height="48"><path d="{shape} {lines}" fill="none" stroke="#ffffff" stroke-width="4" stroke-linejoin="round" stroke-linecap="round"/>'
            f'<path d="{shape}" fill="{colour}"/>' + (f'<path d="{lines}" fill="none" stroke="{colour}" stroke-width="1.6" stroke-linejoin="round" stroke-linecap="round"/>' if lines else '') + f'<g fill="#ffffff">{white}</g></svg>')
