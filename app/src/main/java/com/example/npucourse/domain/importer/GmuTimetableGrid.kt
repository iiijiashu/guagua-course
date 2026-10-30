package com.example.npucourse.domain.importer

/** The observed GMU personal timetable page, including rowspan meetings and unscheduled notes. */
internal object GmuTimetableGrid {
    internal const val SCRIPT = """
        (function(doc) {
            var loc = doc.location;
            if (!loc || loc.protocol !== 'https:' || loc.hostname !== 'gmu.jw.chaoxing.com' ||
                (loc.port && loc.port !== '443') ||
                String(loc.pathname).replace(/\/{2,}/g, '/') !== '/admin/xsd/pkgl/xskb/queryKbForXsd') return null;
            function fail(code) { return {ok:false,code:code || 'GMU_GRID_FORMAT'}; }
            function text(node) { return String(node && node.innerText || '').trim(); }
            function csv(value) { return '"' + String(value).replace(/"/g, '""') + '"'; }
            function weeks(raw) {
                var parts=raw.replace(/\s/g,'').replace(/[，、]/g, ',').split(',').map(function(s){return s.replace(/周$/,'');}), result=[];
                for (var i=0;i<parts.length;i++) {
                    var m=/^(\d{1,2})(?:[-–—～~－](\d{1,2}))?(?:[（(](单|双)[）)])?$/.exec(parts[i]);
                    if (!m) return null;
                    var start=Number(m[1]), end=Number(m[2] || m[1]);
                    if (start<1 || end>30 || end<start) return null;
                    for (var w=start;w<=end;w++) if ((!m[3] || w%2===(m[3]==='单'?1:0)) && result.indexOf(w)<0) result.push(w);
                }
                return result.length ? result.sort(function(a,b){return a-b;}).join(',') : null;
            }
            var table=doc.getElementById('02'), term=doc.getElementById('xnxq1');
            if (!table || !table.getClientRects().length || !term) return fail('GMU_LOADING');
            var firstWeek=doc.getElementById('zxzc'), lastWeek=doc.getElementById('zdzc');
            if (!firstWeek || !lastWeek) return fail();
            if (String(firstWeek.value).trim() || String(lastWeek.value).trim()) return fail('GMU_FILTERED_WEEKS');
            if (!/^20\d{2}-20\d{2}-[12]$/.test(term.value)) return fail();
            var rows=Array.from(table.rows), columns=['','节次','星期一','星期二','星期三','星期四','星期五','星期六','星期日'];
            if (rows.length<3 || rows.length>34 || rows[0].cells.length!==9) return fail();
            for (var h=0;h<9;h++) if (text(rows[0].cells[h])!==columns[h] || rows[0].cells[h].colSpan!==1 || rows[0].cells[h].rowSpan!==1) return fail();
            var footer=rows[rows.length-1], hasFooter=text(footer.cells[0])==='备注';
            var endRow=rows.length-(hasFooter?1:0), grid=[], output=[], scheduled=0, unscheduled=0;
            output.push(['学年学期','课程名称','上课时间','周次','教师','教室','授课内容','教学班组成','教学班名称'].map(csv).join(','));
            for (var r=1;r<endRow;r++) {
                grid[r]=grid[r] || [];
                var c=0;
                for (var k=0;k<rows[r].cells.length;k++) {
                    var cell=rows[r].cells[k];
                    if (!cell.getClientRects().length) continue;
                    while (grid[r][c]) c++;
                    if (c>=9 || cell.colSpan!==1 || cell.rowSpan<1 || r+cell.rowSpan>endRow) return fail();
                    for (var rr=r;rr<r+cell.rowSpan;rr++) {
                        grid[rr]=grid[rr] || [];
                        if (grid[rr][c]) return fail();
                        grid[rr][c]={cell:cell,start:r};
                    }
                    c++;
                }
                if (grid[r].length!==9 || grid[r].filter(Boolean).length!==9 || text(grid[r][1].cell)!==String(r)) return fail();
            }
            for (var row=1;row<endRow;row++) for (var col=2;col<9;col++) {
                var entry=grid[row][col];
                if (entry.start!==row) continue;
                var value=text(entry.cell);
                if (!value) continue;
                if (value.length>30000) return fail('TOO_LARGE');
                var blocks=value.split(/\n\s*\n/).filter(function(s){return s.trim();});
                for (var b=0;b<blocks.length;b++) {
                    var lines=blocks[b].split('\n').map(function(s){return s.trim();}).filter(Boolean);
                    if (lines.length!==5 || !/校区$/.test(lines[0])) return fail();
                    var name=/^(.+)[（(](理论|实验|其他)[）)]$/.exec(lines[1]);
                    var teacherWeek=/^(.+?)\s+(\d.*周)$/.exec(lines[2]);
                    var parsedWeeks=teacherWeek && weeks(teacherWeek[2]);
                    if (!name || !parsedWeeks || !lines[3] || !/^(考试|考查|考核)$/.test(lines[4])) return fail();
                    output.push([term.value,name[1],'星期'+'一二三四五六日'[col-2]+' 第'+row+'-'+(row+entry.cell.rowSpan-1)+'节',
                        parsedWeeks,teacherWeek[1],lines[3],name[2]+'；'+lines[0]+'；原周次：'+teacherWeek[2],'',''].map(csv).join(','));
                    if (++scheduled>5000) return fail('TOO_LARGE');
                }
            }
            if (hasFooter) {
                if (footer.cells.length!==2 || footer.cells[1].colSpan!==8) return fail();
                var notes=text(footer.cells[1]);
                if (notes.length>30000) return fail('TOO_LARGE');
                var noteLines=notes.split('\n').map(function(s){return s.trim();}).filter(Boolean);
                for (var n=0;n<noteLines.length;n++) {
                    var note=/^(理论|实验|其他)课程[:：]\s*(.+)$/.exec(noteLines[n]);
                    if (!note) return fail();
                    var fields=note[2].split(/[；;]/).map(function(s){return s.trim();});
                    if (fields.length<4 || !fields[0]) return fail();
                    var noteWeeks=fields[2]==='周' || !fields[2] ? '' : weeks(fields[2]);
                    if (noteWeeks===null) return fail();
                    output.push([term.value,fields[0],'',noteWeeks,fields[1],'',noteLines[n],'',fields[3]].map(csv).join(','));
                    unscheduled++;
                }
            }
            if (!scheduled) return fail('NO_COURSE_TABLE');
            var result=output.join('\r\n');
            if (result.length>800000) return fail('TOO_LARGE');
            return {ok:true,csv:result,rowCount:scheduled+unscheduled,scheduledCount:scheduled,unscheduledCount:unscheduled,format:'gmu-grid',term:term.value};
        })
    """
}
