package com.kynos88.rog.fps

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/** Custom Canvas chart used by the five independent FPS report cards. */
class FpsTelemetryChartView(context: Context, private val spec: Spec, private val durationMs: Long = 0L) : View(context) {
    sealed class Spec {
        data class Fps(val values: List<Float>, val refresh: Float) : Spec()
        data class Single(val title: String, val values: List<Float>, val legend: String, val color: Int, val unit: String) : Spec()
        data class Multi(val title: String, val series: List<List<Float>>, val legends: List<String>, val colors: List<Int>) : Spec()
        data class Threshold(val title: String, val values: List<Float>, val unit: String, val legends: List<String>, val colors: List<Int>, val thresholds: List<Float>) : Spec()
    }
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0xFF2C2C2C.toInt(); strokeWidth=dp(1f) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color=com.kynos88.rog.RogTextTheme.colorOverride(context) ?: 0xFFBDBDBD.toInt(); textSize=dp(9f) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE; strokeWidth=dp(2f); strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.FILL }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left=dp(43f); val right=width-dp(if (spec is Spec.Multi) 56f else 48f); val top=dp(10f); val bottom=height-dp(if (spec is Spec.Multi) 56f else 45f)
        if (right<=left || bottom<=top) return
        val series: List<List<Float>>
        val colors: List<Int>
        val unit: String
        val minY: Float; val maxY: Float
        when(val s=spec) {
            is Spec.Fps -> {
                series=listOf(s.values); colors=listOf(0xFF42A5F5.toInt()); unit="FPS"; minY=0f
                val observed = s.values.filter { it.isFinite() && it > 0f }.maxOrNull() ?: 0f
                val refreshGuide = s.refresh.takeIf { it.isFinite() && it > 0f } ?: 120f
                maxY = max(max(refreshGuide, observed) * 1.10f, 1f)
            }
            is Spec.Single -> { series=listOf(s.values); colors=listOf(s.color); unit=s.unit; val valid=s.values.filter{it.isFinite()&&it>=0}; minY=valid.minOrNull()?:0f; maxY=max(valid.maxOrNull()?:1f,minY+1f) }
            is Spec.Multi -> { series=s.series; colors=s.colors; unit="MHz"; val valid=s.series.flatten().filter{it.isFinite()&&it>0}; minY=valid.minOrNull()?:0f; maxY=max(valid.maxOrNull()?:1f,minY+1f) }
            is Spec.Threshold -> { series=listOf(s.values); colors=s.colors; unit=s.unit; val valid=s.values.filter{it.isFinite()&&it>=0}; minY=valid.minOrNull()?:0f; maxY=max(valid.maxOrNull()?:1f,minY+1f) }
        }
        // 5 Y labels and horizontal grid lines; leave the right edge clear for endpoint values.
        for(i in 0..4) {
            val fraction=i/4f; val y=bottom-(bottom-top)*fraction
            canvas.drawLine(left,y,right,y,grid)
            val value=minY+(maxY-minY)*fraction
            val label=if(unit=="FPS") "${value.roundToInt()}FPS" else "${value.roundToInt()}$unit"
            canvas.drawText(label,0f,y+dp(3f),text)
        }
        series.forEachIndexed { index, values ->
            if(values.size<1) return@forEachIndexed
            if(spec is Spec.Fps) drawThresholdLine(canvas,values,left,right,top,bottom,minY,maxY,listOf(0xFF42A5F5.toInt(),0xFFFFA726.toInt(),0xFFEF5350.toInt()),listOf(spec.refresh*.85f,spec.refresh*.60f))
            else if(spec is Spec.Threshold) drawThresholdLine(canvas,values,left,right,top,bottom,minY,maxY,spec.colors,spec.thresholds)
            else drawSeries(canvas,values,left,right,top,bottom,minY,maxY,colors[index.coerceAtMost(colors.lastIndex)])
            if (spec !is Spec.Multi) {
                val last=values.indexOfLast{it.isFinite()&&it>=0f}
                if(last>=0) {
                    val y=bottom-(bottom-top)*((values[last]-minY)/(maxY-minY)).coerceIn(0f,1f)
                    val value=String.format(java.util.Locale.US,"%.0f%s",values[last],unit)
                    canvas.drawText(value,(right+dp(4f)).coerceAtMost(width-text.measureText(value)),(y+dp(3f)).coerceIn(top+dp(7f),bottom-dp(2f)),text)
                }
            }
        }
        if (spec is Spec.Multi) {
            val endpoints = spec.series.mapNotNull { values -> values.lastOrNull { it.isFinite() && it > 0f } }
            if (endpoints.isNotEmpty()) {
                val avg = endpoints.average().toFloat()
                val y = bottom - (bottom-top) * ((avg-minY)/(maxY-minY)).coerceIn(0f,1f)
                val value = String.format(java.util.Locale.US, "Avg %.0f%s", avg, unit)
                canvas.drawText(value, (right+dp(4f)).coerceAtMost(width-text.measureText(value)), (y+dp(3f)).coerceIn(top+dp(7f),bottom-dp(2f)), text)
            }
        }
        val totalMs=(specDurationMs(series.firstOrNull()?.size?:0)).coerceAtLeast(0L)
        val mid=totalMs/2
        canvas.drawText("0s",left,bottom+dp(14f),text)
        canvas.drawText(formatTime(mid),((left+right)/2)-dp(10f),bottom+dp(14f),text)
        val end=formatTime(totalMs); canvas.drawText(end,(right-text.measureText(end)).coerceAtLeast(left),bottom+dp(14f),text)
        drawLegend(canvas)
    }

    private fun specDurationMs(count:Int):Long = durationMs.takeIf { it > 0L } ?: (count.coerceAtLeast(1)-1L)*1000L
    private fun formatTime(ms:Long):String { val sec=ms/1000; return if(sec<60) "${sec}s" else "${sec/60}m${sec%60}s" }
    private fun y(value:Float,min:Float,max:Float,top:Float,bottom:Float)=bottom-(bottom-top)*((value-min)/(max-min)).coerceIn(0f,1f)
    private fun x(index:Int,size:Int,left:Float,right:Float)=left+(right-left)*(index.toFloat()/max(1,size-1))
    private fun drawSeries(c:Canvas,v:List<Float>,l:Float,r:Float,t:Float,b:Float,min:Float,max:Float,color:Int) {
        val path=Path(); var started=false
        v.forEachIndexed { i,value -> if(!value.isFinite()||value<0f){started=false;return@forEachIndexed}; val xx=x(i,v.size,l,r); val yy=y(value,min,max,t,b); if(!started){path.moveTo(xx,yy);started=true}else path.lineTo(xx,yy) }
        line.color=color;c.drawPath(path,line)
    }
    private fun drawThresholdLine(c:Canvas,v:List<Float>,l:Float,r:Float,t:Float,b:Float,min:Float,max:Float,colors:List<Int>,thresholds:List<Float>) {
        for(i in 1 until v.size) {
            val a=v[i-1];val z=v[i];if(!a.isFinite()||!z.isFinite()||a<0f||z<0f)continue
            val value=(a+z)/2f
            val bucket=thresholds.count{value<it}.let { if(spec is Spec.Fps) when { value>=thresholds[0]->0; value>=thresholds[1]->1; else->2 } else when { value<thresholds[0]->0; thresholds.size>1&&value<=thresholds[1]->1; else->2 } }
            line.color=colors[bucket.coerceIn(colors.indices)];c.drawLine(x(i-1,v.size,l,r),y(a,min,max,t,b),x(i,v.size,l,r),y(z,min,max,t,b),line)
        }
        if(v.size==1&&v[0].isFinite()){dot.color=colors.first();c.drawCircle(l,y(v[0],min,max,t,b),dp(3f),dot)}
    }
    private fun drawLegend(c:Canvas) {
        val entries=when(val s=spec){
            is Spec.Fps->listOf("Stable" to 0xFF42A5F5.toInt(),"Minor Drop" to 0xFFFFA726.toInt(),"Severe Drop" to 0xFFEF5350.toInt())
            is Spec.Single->listOf(s.legend to s.color)
            is Spec.Multi->s.legends.mapIndexed{i,n->n to s.colors[i.coerceAtMost(s.colors.lastIndex)]}
            is Spec.Threshold->s.legends.mapIndexed{i,n->n to s.colors[i.coerceAtMost(s.colors.lastIndex)]}
        }
        val cols=if(spec is Spec.Multi) 4 else entries.size
        val gap=width.toFloat()/cols
        entries.forEachIndexed { i,e -> val row=if(spec is Spec.Multi) i/4 else 0; val col=if(spec is Spec.Multi) i%4 else i; val xx=dp(4f)+col*gap; val yy=height-dp(if(spec is Spec.Multi) (24- row*12).toFloat() else 12f); dot.color=e.second;c.drawCircle(xx,yy-dp(3f),dp(3f),dot);text.textSize=dp(8f);c.drawText(e.first,xx+dp(6f),yy,text) }
    }
}
