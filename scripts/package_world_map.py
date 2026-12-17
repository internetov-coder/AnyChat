#!/usr/bin/env python3
"""Package the Natural Earth v5.1.2 GeoJSON used by the offline chat map."""
import gzip
import json
from pathlib import Path
import sys


def point(lon, lat):
    return [round((lon + 180) / 360 * 60000), round((90 - lat) / 180 * 60000)]


def simplify(points, tolerance):
    if len(points) < 5:
        return points
    keep = {0, len(points) - 1}
    ranges = [(0, len(points) - 1)]
    while ranges:
        first, last = ranges.pop()
        ax, ay = points[first]
        bx, by = points[last]
        dx, dy = bx - ax, by - ay
        length = dx * dx + dy * dy
        farthest, limit = None, tolerance * tolerance
        for i in range(first + 1, last):
            x, y = points[i][0] - ax, points[i][1] - ay
            along = max(0, min(1, (x * dx + y * dy) / length)) if length else 0
            distance = (x - along * dx) ** 2 + (y - along * dy) ** 2
            if distance > limit:
                farthest, limit = i, distance
        if farthest is not None:
            keep.add(farthest)
            ranges.extend(((first, farthest), (farthest, last)))
    return [points[i] for i in sorted(keep)]


def ring(source, tolerance):
    result = []
    for lon, lat, *_ in source[:-1]:
        value = point(lon, lat)
        if not result or result[-1] != value:
            result.append(value)
    result = simplify(result, tolerance)
    if len(result) < 3:
        return []
    encoded, x, y = [], 0, 0
    for next_x, next_y in result:
        encoded.extend([next_x - x, next_y - y])
        x, y = next_x, next_y
    return encoded


def pack(countries, cities, tolerance):
    shapes = []
    labels = []
    for feature in countries:
        shape = feature['geometry']
        info = feature['properties']
        parts = shape['coordinates']
        if shape['type'] == 'Polygon':
            parts = [parts]
        for polygon in parts:
            exterior = ring(polygon[0], tolerance)
            if not exterior:
                continue
            rings = [exterior, *(value for item in polygon[1:] if (value := ring(item, tolerance)))]
            shapes.append(rings)
        english = info['NAME_EN'] or info['NAME']
        labels.append([*point(info['LABEL_X'], info['LABEL_Y']), info['LABELRANK'], english,
                       info['NAME_RU'] or english, info['NAME_UK'] or english])
    cities = sorted(cities, key=lambda item: (
        item['properties']['adm0cap'] != 1, -item['properties']['pop_max']))
    towns = [[*point(*item['geometry']['coordinates']), item['properties']['scalerank'],
              item['properties']['name']]
             for item in cities if item['properties']['pop_max'] >= 55000
             or item['properties']['adm0cap'] == 1]
    return {'polygons': shapes, 'countries': sorted(labels, key=lambda label: label[2]), 'cities': towns}


def main():
    source, target = map(Path, sys.argv[1:])
    def features(name):
        return json.loads((source / (name + '.geojson')).read_bytes())['features']
    for name, detail in [('overview', '110m'), ('detail', '50m')]:
        result = pack(features(f'ne_{detail}_admin_0_countries'),
                      features('ne_50m_populated_places_simple') if detail == '50m' else [],
                      3.0 if detail == '50m' else 1.5)
        data = json.dumps(result, ensure_ascii=False, separators=(',', ':')).encode()
        (target / f'world-{name}.json.gz').write_bytes(gzip.compress(data, mtime=0))


if __name__ == '__main__':
    main()
