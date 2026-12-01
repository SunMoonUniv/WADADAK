import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:wadadak_design_system/wadadak_design_system.dart';

import '../../my/my_avatar.dart';

/// 달리기 준비 화면의 내 기록 카드(Figma A2 · Rank / My rank card · 연라임).
/// 아바타는 내 프로필 사진이고, 없으면 기본 아바타다.
class MyRecordCard extends ConsumerWidget {
  const MyRecordCard({
    super.key,
    this.rank = '',
    required this.name,
    required this.meta,
    required this.value,
    this.onTap,
    this.mine = true,
  });

  /// 내 기록이 아니면(공개 기록 상대) 내 사진 대신 기본 아바타를 쓴다.
  final bool mine;

  /// 순위. 없으면(자유 러닝 · 고스트 상대) 순위 칸을 뺀다.
  final String rank;
  final String name, meta, value;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context, WidgetRef ref) => WdMyRankCard(
    WdRank(
      rank: rank,
      name: name,
      meta: meta,
      value: value,
      avatar: mine ? ref.watch(myAvatarProvider) : null,
    ),
    color: WdColors.limeSoft,
    onTap: onTap,
  );
}
