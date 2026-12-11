import 'dart:math' as math;

import 'run_lap.dart';

/// Calculation version whose calories use CALORIE_V2 (ACSM oxygen cost).
const runCaloriesV2Version = 'PACE_V5';

/// Walk/run switch speed (about 7.2 km/h). Slower travels use the walking cost.
const runCaloriesWalkMaxMps = 2.0;

/// Descent saving per metre down: 0.9 ml/kg when nearly flat, 2.5 less per
/// unit grade, none from a 36% grade (Minetti 2002 curve, approximated).
const runCaloriesDescentMlPerKgM = 0.9;
const runCaloriesDescentGradeLoss = 2.5;

/// One climb counted in the elevation gain (or a descent found the same way
/// on flipped heights). Times are elapsed ms; the height is positive.
class RunClimb {
  const RunClimb(this.startMs, this.endMs, this.heightM);
  final int startMs, endMs;
  final double heightM;
}

bool _walking(RunTravel t) =>
    t.distanceM * 1000 < runCaloriesWalkMaxMps * (t.endMs - t.startMs);

/// Estimated calories. Keep the order of operations identical to the server
/// RunCalories so app and server produce the same value.
///
/// - CALORIE_V1 (PACE_V4 or older, or no version): weight × distance (km).
///   Older records are never recalculated with the new formula.
/// - CALORIE_V2 (PACE_V5): walking travels use Pandolf (1977)
///   1.5 + 1.5·v² W/kg (20.92 J per ml O2); running travels use ACSM
///   0.2 ml/kg/m plus resting 3.5 ml/kg/min. Each counted climb adds its
///   height × (1.8 walking / 0.9 running ml/kg/m), weighted by the walking and
///   running travel time inside the climb. Each descent subtracts its height ×
///   max(0, 0.9 − 2.5 × grade), grade = height ÷ travel distance inside the
///   descent; no travel there means no subtraction. Stops, pauses and GPS gaps
///   add nothing.
double? estimateRunCalories(
  double? weightKg,
  double distanceM, {
  String? version,
  Iterable<RunTravel> travels = const [],
  Iterable<RunClimb> climbs = const [],
  Iterable<RunClimb> descents = const [],
}) {
  if (weightKg == null ||
      !weightKg.isFinite ||
      weightKg < 20 ||
      weightKg > 300 ||
      !distanceM.isFinite ||
      distanceM < 0) {
    return null;
  }
  if (version != runCaloriesV2Version) return weightKg * distanceM / 1000;
  var oxygen = 0.0;
  for (final t in travels) {
    final dt = t.endMs - t.startMs;
    if (dt <= 0) continue;
    if (_walking(t)) {
      final speed = t.distanceM * 1000 / dt;
      oxygen += (1.5 + 1.5 * speed * speed) * dt / 1000.0 / 20.92;
    } else {
      oxygen += 0.2 * t.distanceM + 3.5 * dt / 60000.0;
    }
  }
  for (final c in climbs) {
    if (!(c.heightM > 0)) continue;
    var walkMs = 0, runMs = 0;
    for (final t in travels) {
      final overlap =
          math.min<int>(t.endMs, c.endMs) - math.max<int>(t.startMs, c.startMs);
      if (overlap <= 0) continue;
      if (_walking(t)) {
        walkMs += overlap;
      } else {
        runMs += overlap;
      }
    }
    oxygen += walkMs + runMs == 0
        ? 0.9 * c.heightM
        : c.heightM * (1.8 * walkMs + 0.9 * runMs) / (walkMs + runMs);
  }
  for (final d in descents) {
    if (!(d.heightM > 0)) continue;
    var distance = 0.0;
    for (final t in travels) {
      final dt = t.endMs - t.startMs;
      final overlap =
          math.min<int>(t.endMs, d.endMs) - math.max<int>(t.startMs, d.startMs);
      if (dt <= 0 || overlap <= 0) continue;
      distance += t.distanceM * overlap / dt;
    }
    // Without travel the grade is unknown, so nothing is subtracted.
    if (!(distance > 0)) continue;
    oxygen -=
        d.heightM *
        math.max<double>(
          0,
          runCaloriesDescentMlPerKgM -
              runCaloriesDescentGradeLoss * d.heightM / distance,
        );
  }
  return oxygen * weightKg / 200.0;
}

String formatRunCalories(double? calories, {bool unit = true}) =>
    calories == null || !calories.isFinite || calories < 0
    ? '—'
    : '${calories.round()}${unit ? ' kcal' : ''}';
