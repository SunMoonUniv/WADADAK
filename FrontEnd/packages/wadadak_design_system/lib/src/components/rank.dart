import 'package:flutter/material.dart';

import '../tokens.dart';
import 'cards.dart';
import 'surface.dart';

class WdRank {
  const WdRank({required this.rank, required this.name, required this.meta, required this.value, this.avatar});

  final String rank;
  final String name;

  /// 예: "4′39″/km · 09.07"
  final String meta;

  /// 예: "24:12"
  final String value;
  final ImageProvider? avatar;
}

/// 랭킹 행 아바타(30). 사진이 없으면 [WdAvatar]의 기본 아바타를 그린다.
Widget _avatar(ImageProvider? image) => WdAvatar(size: 30, image: image);

/// Rank row — 랭킹 한 줄 (h74).
class WdRankRow extends StatelessWidget {
  const WdRankRow(this.data, {super.key, this.onTap});

  final WdRank data;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final row = SizedBox(
      height: 74,
      child: Row(
        spacing: 11,
        children: [
          SizedBox(
            width: 26,
            child: Text(data.rank, style: WdText.raw(14, FontWeight.w700, 22).copyWith(color: WdColors.ink)),
          ),
          _avatar(data.avatar),
          Expanded(
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: 2,
              children: [
                Text(data.name,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: WdText.raw(14, FontWeight.w500, 22).copyWith(color: WdColors.ink)),
                Text(data.meta, style: WdText.raw(12, FontWeight.w400, 16).copyWith(color: WdColors.muted)),
              ],
            ),
          ),
          Text(data.value, style: WdText.raw(16, FontWeight.w700, 22).copyWith(color: WdColors.ink)),
        ],
      ),
    );
    return onTap == null ? row : InkWell(onTap: onTap, child: row);
  }
}

/// Rank / List (top 5 · compact) — soft 카드 안 랭킹 목록. compact는 meta에 날짜를 빼면 된다.
class WdRankList extends StatelessWidget {
  const WdRankList({super.key, required this.ranks, this.onTap, this.canTap});

  final List<WdRank> ranks;
  final ValueChanged<int>? onTap;

  /// 줄마다 누를 수 있는지. false인 줄(예: 내 줄)은 눌림 효과 없이 그린다. 없으면 [onTap]이 있을 때 모든 줄을 누를 수 있다.
  final bool Function(int index)? canTap;

  @override
  Widget build(BuildContext context) => WdSurface(
        padding: const EdgeInsets.symmetric(horizontal: WdSpace.s14, vertical: 13),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            for (var i = 0; i < ranks.length; i++) ...[
              if (i > 0) const Divider(height: 1, thickness: 1, color: WdColors.map),
              WdRankRow(ranks[i], onTap: onTap != null && (canTap?.call(i) ?? true) ? () => onTap!(i) : null),
            ],
          ],
        ),
      );
}

/// Rank / My rank card — 내 순위 강조 (--record-self-*).
class WdMyRankCard extends StatelessWidget {
  const WdMyRankCard(this.data, {super.key, this.onTap, this.color = WdColors.recordSelfSurface});

  final WdRank data;
  final VoidCallback? onTap;

  /// 카드 배경. 달리기 준비 화면의 내 기록 카드는 [WdColors.limeSoft]를 쓴다.
  final Color color;

  @override
  Widget build(BuildContext context) => WdSurface(
        color: color,
        radius: WdRadius.r12,
        border: const BorderSide(color: WdColors.recordSelfBorder),
        // 기본 84. 큰 글씨(접근성)에서는 잘리지 않게 내용만큼 늘어난다.
        padding: const EdgeInsets.symmetric(horizontal: WdSpace.s12, vertical: WdSpace.s8),
        minHeight: 84,
        onTap: onTap,
        child: Row(
          spacing: 11,
          children: [
            // 순위가 없는 기록(자유 러닝 · 고스트 상대)은 순위 칸을 비우지 않고 뺀다.
            if (data.rank.isNotEmpty)
              Text(data.rank,
                  style: WdText.raw(14, FontWeight.w700, 21).copyWith(color: WdColors.recordSelfTextPrimary)),
            _avatar(data.avatar),
            Expanded(
              child: Column(
                mainAxisAlignment: MainAxisAlignment.center,
                crossAxisAlignment: CrossAxisAlignment.start,
                spacing: 2,
                children: [
                  Text(data.name,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: WdText.raw(14, FontWeight.w700, 21).copyWith(color: WdColors.recordSelfTextPrimary)),
                  Text(data.meta,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: WdText.raw(12, FontWeight.w400, 16).copyWith(color: WdColors.recordSelfTextSecondary)),
                ],
              ),
            ),
            Text(data.value, style: WdText.raw(16, FontWeight.w700, 21).copyWith(color: WdColors.recordSelfValue)),
          ],
        ),
      );
}
