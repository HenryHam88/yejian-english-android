package app.yejian.english.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yejian.english.AppState
import app.yejian.english.domain.cards.*
import app.yejian.english.ui.theme.LocalYejian

@Composable
internal fun CardConfirmation(state: AppState, initial: DedupPlan, demo: Boolean, close: () -> Unit, accept: (DedupPlan) -> Unit) {
    val fixed = remember(initial) { initial.items.filterNot { it.action == PlanAction.PENDING }.map { it.candidate } }
    val questions = remember(initial) {
        initial.items.filter { it.action == PlanAction.PENDING }.flatMap { item ->
            item.candidate.occurrences.map { item.candidate to it }
        }
    }
    val answers = remember(initial) { mutableStateMapOf<Int,Candidate>() }
    val plan = state.book.plan(fixed + answers.values,CardMode.RECOGNIZE,demo)
    val left = questions.size - answers.size
    AlertDialog(close,containerColor=LocalYejian.current.surface,
        title={ Text("确认制卡") },
        text={
            Column {
                Text("新建 ${plan.newCount} 张 · 复用 ${plan.reuseCount} 张")
                if (left > 0) Caption("还有 $left 处需要选择词义。未选择的原句这次会跳过。")
                LazyColumn(Modifier.heightIn(max=360.dp)) {
                    itemsIndexed(questions) { i,(cand,occ) ->
                        val word = cand.point.headword
                        val entries = remember(word) {
                            (state.dict.lookup(word) + listOfNotNull(state.dict.phraseEntry(word))).distinct()
                        }
                        HorizontalDivider(Modifier.padding(vertical=10.dp))
                        Text(word,style=MaterialTheme.typography.titleMedium)
                        Text(state.resolveOccurrence(occ) ?: occ.surface)
                        entries.forEach { entry ->
                            entry.senses.forEach { sense ->
                                val point = TestPoint(word,entry.pos,sense.id)
                                val selected = answers[i]?.point == point
                                TextButton({
                                    if (selected) answers.remove(i)
                                    else answers[i] = Candidate(point,sense.zh,listOf(occ),false)
                                }) { Text((if (selected) "✓ " else "") + entry.pos + "  " + sense.zh) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton={ TextButton({ accept(plan) },enabled=plan.items.isNotEmpty()) {
            Text(if (left > 0) "仅收已确认项" else "制卡")
        } },
        dismissButton={ TextButton(close) { Text("取消") } })
}
