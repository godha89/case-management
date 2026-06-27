import { useState } from "react";

/* ── Palette ───────────────────────────────────────────── */
const P = {
  teal:   { f:"#E1F5EE", s:"#1D9E75", t:"#085041", m:"#5DCAA5" },
  amber:  { f:"#FAEEDA", s:"#BA7517", t:"#412402", m:"#FAC775" },
  violet: { f:"#EEEDFE", s:"#7F77DD", t:"#26215C", m:"#AFA9EC" },
  blue:   { f:"#E6F1FB", s:"#378ADD", t:"#042C53", m:"#85B7EB" },
  gray:   { f:"#F1EFE8", s:"#5F5E5A", t:"#2C2C2A", m:"#B4B2A9" },
  coral:  { f:"#FAECE7", s:"#D85A30", t:"#4A1B0C", m:"#F0997B" },
};

/* ── Table definitions ─────────────────────────────────── */
const TBLS = [
  { id:"repair_reason_codes", pal:"teal", cols:[
    {n:"reason_id",   t:"SMALLSERIAL", k:"PK"},
    {n:"reason_code", t:"VARCHAR(64)",  x:"UNIQUE"},
    {n:"description", t:"TEXT"},
    {n:"is_active",   t:"BOOLEAN"},
  ]},
  { id:"case_repair_reasons", pal:"blue", cols:[
    {n:"id",           t:"BIGSERIAL",   k:"PK"},
    {n:"case_id",      t:"BIGINT",      k:"FK"},
    {n:"reason_id",    t:"SMALLINT",    k:"FK"},
    {n:"repair_notes", t:"TEXT",         z:true},
    {n:"added_at",     t:"TIMESTAMPTZ"},
    {n:"added_by",     t:"VARCHAR(128)", z:true},
  ]},
  { id:"cases", pal:"teal", cols:[
    {n:"case_id",         t:"BIGSERIAL",    k:"PK"},
    {n:"case_number",     t:"VARCHAR(64)",  x:"UNIQUE"},
    {n:"customer_id",     t:"VARCHAR(64)",  x:"ext. ref"},
    {n:"journey_name",    t:"VARCHAR(128)"},
    {n:"status",          t:"case_status",  x:"ENUM · IDX"},
    {n:"retry_count",     t:"INT",          x:"DEFAULT 0"},
    {n:"metadata",        t:"JSONB",        z:true},
    {n:"created_at",      t:"TIMESTAMPTZ"},
    {n:"updated_at",      t:"TIMESTAMPTZ",  x:"TRG · IDX"},
    {n:"completed_at",    t:"TIMESTAMPTZ",  z:true},
    {n:"locked_by",       t:"VARCHAR(128)", z:true, isNew:true},
    {n:"locked_at",       t:"TIMESTAMPTZ",  z:true, isNew:true},
    {n:"lock_expires_at", t:"TIMESTAMPTZ",  z:true, isNew:true, x:"crash safety"},
    {n:"version",         t:"INT",          x:"OCC · DEFAULT 1"},
  ]},
  { id:"case_status_history", pal:"amber", cols:[
    {n:"history_id", t:"BIGSERIAL",    k:"PK"},
    {n:"case_id",    t:"BIGINT",       k:"FK"},
    {n:"old_status", t:"case_status",  z:true},
    {n:"new_status", t:"case_status"},
    {n:"changed_by", t:"VARCHAR(128)", z:true},
    {n:"changed_at", t:"TIMESTAMPTZ",  x:"IDX"},
  ]},
  { id:"case_replay_history", pal:"violet", cols:[
    {n:"replay_id",         t:"BIGSERIAL",     k:"PK"},
    {n:"case_id",           t:"BIGINT",         k:"FK"},
    {n:"attempt_number",    t:"INT",            x:"UNIQUE*"},
    {n:"pre_replay_status", t:"case_status"},
    {n:"outcome",           t:"replay_outcome", x:"ENUM"},
    {n:"idempotency_key",   t:"VARCHAR(128)",   x:"UNIQUE", isNew:true},
    {n:"error_detail",      t:"TEXT",           z:true},
    {n:"triggered_by",      t:"VARCHAR(128)",   z:true},
    {n:"triggered_at",      t:"TIMESTAMPTZ",   x:"IDX"},
    {n:"completed_at",      t:"TIMESTAMPTZ",   z:true},
  ]},
];

/* ── Table card (Schema view) ──────────────────────────── */
function TCard({ tbl }) {
  const p = P[tbl.pal];
  const lockStart = tbl.cols.findIndex(c => c.isNew && c.n === "locked_by");
  return (
    <div style={{border:`1px solid ${p.m}`,borderRadius:8,overflow:"hidden"}}>
      {/* Header */}
      <div style={{background:p.f,borderBottom:`1px solid ${p.m}`,padding:"6px 12px",
        display:"flex",justifyContent:"space-between",alignItems:"center"}}>
        <span style={{fontFamily:"monospace",fontSize:11,fontWeight:700,color:p.t}}>{tbl.id}</span>
        <span style={{fontSize:10,color:p.s,opacity:.7}}>{tbl.cols.length} cols</span>
      </div>
      {/* Column header */}
      <div style={{display:"grid",gridTemplateColumns:"26px 1fr 1fr auto",
        padding:"2px 10px",background:"#fafafa",borderBottom:"1px solid #f0f0f0"}}>
        {["","COLUMN","TYPE",""].map((h,i)=>(
          <span key={i} style={{fontSize:8.5,color:"#ccc",fontWeight:600,letterSpacing:".08em"}}>{h}</span>
        ))}
      </div>
      {/* Rows */}
      {tbl.cols.map((c,i)=>(
        <div key={c.n}>
          {/* Lock section divider */}
          {i === lockStart && (
            <div style={{height:1,background:`${p.m}44`,position:"relative",margin:"1px 0"}}>
              <span style={{position:"absolute",right:8,top:-7,fontSize:8,
                color:p.s,background:"#fff",padding:"0 4px",letterSpacing:".05em"}}>
                SCHEDULER LOCK
              </span>
            </div>
          )}
          <div style={{
            display:"grid",gridTemplateColumns:"26px 1fr 1fr auto",
            padding:"3px 10px",gap:4,alignItems:"center",
            background:c.isNew?`${p.f}77`:i%2===0?"#fff":"#fafafa",
            borderBottom:i<tbl.cols.length-1?"1px solid #f5f5f5":"none",
          }}>
            {/* Key badge */}
            <div>{c.k&&(
              <span style={{fontSize:8,fontWeight:700,padding:"1px 3px",borderRadius:3,
                background:c.k==="PK"?"#E1F5EE":"#FAEEDA",
                color:c.k==="PK"?"#085041":"#633806",
                border:`0.5px solid ${c.k==="PK"?"#5DCAA5":"#FAC775"}`}}>
                {c.k}
              </span>
            )}</div>
            {/* Name */}
            <span style={{fontFamily:"monospace",fontSize:10.5,fontWeight:c.k?600:400,
              color:c.k==="PK"?"#085041":c.k==="FK"?"#633806":"#1f2937"}}>
              {c.n}{c.z&&<span style={{color:"#9ca3af"}}>?</span>}
            </span>
            {/* Type */}
            <span style={{fontFamily:"monospace",fontSize:10,color:"#6b7280"}}>{c.t}</span>
            {/* Annotations */}
            <div style={{display:"flex",gap:3,alignItems:"center",justifyContent:"flex-end"}}>
              {c.isNew&&<span style={{fontSize:8,fontWeight:700,padding:"1px 3px",borderRadius:3,
                background:"#E6F1FB",color:"#042C53",border:"0.5px solid #85B7EB"}}>NEW</span>}
              {c.x&&<span style={{fontSize:9,color:"#bbb",whiteSpace:"nowrap"}}>{c.x}</span>}
            </div>
          </div>
        </div>
      ))}
    </div>
  );
}

/* ── Schema View ───────────────────────────────────────── */
function SchemaView() {
  const [rrc,crr,cases,csh,crh] = TBLS;
  return (
    <div style={{display:"flex",flexDirection:"column",gap:10}}>
      {/* Row 1: lookup tables */}
      <div style={{display:"grid",gridTemplateColumns:"1fr 1fr",gap:10}}>
        <TCard tbl={rrc}/><TCard tbl={crr}/>
      </div>
      {/* Row 2: main table */}
      <TCard tbl={cases}/>
      {/* Row 3: history tables */}
      <div style={{display:"grid",gridTemplateColumns:"1fr 1fr",gap:10}}>
        <TCard tbl={csh}/><TCard tbl={crh}/>
      </div>
      {/* Enum types */}
      <div style={{border:"1px solid #e5e7eb",borderRadius:6,padding:"8px 12px",background:"#fafafa"}}>
        <div style={{fontSize:8.5,color:"#ccc",fontWeight:600,letterSpacing:".08em",marginBottom:6}}>ENUM TYPES</div>
        <div style={{fontFamily:"monospace",fontSize:10.5,marginBottom:3}}>
          <b style={{color:"#1D9E75"}}>case_status</b>
          <span style={{color:"#6b7280"}}>&nbsp;→ NEW · IN_PROGRESS · REPAIR · REJECTED · COMPLETED · FAILED</span>
        </div>
        <div style={{fontFamily:"monospace",fontSize:10.5}}>
          <b style={{color:"#7F77DD"}}>replay_outcome</b>
          <span style={{color:"#6b7280"}}>&nbsp;→ IN_PROGRESS · SUCCESS · FAILURE</span>
        </div>
      </div>
      {/* Legend */}
      <div style={{display:"flex",gap:14,flexWrap:"wrap",paddingTop:2}}>
        {[{b:"PK",bg:"#E1F5EE",c:"#085041",bd:"#5DCAA5",d:"Primary key"},
          {b:"FK",bg:"#FAEEDA",c:"#633806",bd:"#FAC775",d:"Foreign key"},
          {b:"NEW",bg:"#E6F1FB",c:"#042C53",bd:"#85B7EB",d:"Added in this revision"}].map(x=>(
          <div key={x.b} style={{display:"flex",alignItems:"center",gap:5}}>
            <span style={{fontSize:8,fontWeight:700,padding:"1px 4px",borderRadius:3,
              background:x.bg,color:x.c,border:`0.5px solid ${x.bd}`}}>{x.b}</span>
            <span style={{fontSize:11,color:"#6b7280"}}>{x.d}</span>
          </div>
        ))}
        <div style={{display:"flex",alignItems:"center",gap:4}}>
          <span style={{fontFamily:"monospace",fontSize:11,color:"#9ca3af"}}>col?</span>
          <span style={{fontSize:11,color:"#6b7280"}}>Nullable</span>
        </div>
      </div>
    </div>
  );
}

/* ── Data Flow View ────────────────────────────────────── */
function DataFlowView() {
  const AR = "url(#dfa)";
  const CX = 305, NW = 278, nx = CX - NW/2;

  const Box2 = ({y, fill, stroke, title, sub}) => {
    const tc = fill==="#E1F5EE"?"#085041":fill==="#EEEDFE"?"#26215C":fill==="#FAEEDA"?"#412402":fill==="#E6F1FB"?"#042C53":"#2C2C2A";
    return (
      <g>
        <rect x={nx} y={y} width={NW} height={52} rx={6} fill={fill} stroke={stroke} strokeWidth={0.5}/>
        <text x={CX} y={y+17} textAnchor="middle" dominantBaseline="central"
          fontSize={12} fontWeight={500} fill={tc}>{title}</text>
        <text x={CX} y={y+36} textAnchor="middle" dominantBaseline="central"
          fontSize={10} fill="#888">{sub}</text>
      </g>
    );
  };

  const Box1 = ({y, w=NW-24, fill, stroke, title}) => (
    <g>
      <rect x={CX-w/2} y={y} width={w} height={34} rx={6} fill={fill} stroke={stroke} strokeWidth={0.5}/>
      <text x={CX} y={y+17} textAnchor="middle" dominantBaseline="central"
        fontSize={12} fontWeight={500} fill="#2C2C2A">{title}</text>
    </g>
  );

  const Dia = ({cy, label}) => (
    <g>
      <polygon points={`${CX},${cy-20} ${CX+62},${cy} ${CX},${cy+20} ${CX-62},${cy}`}
        fill="#F1EFE8" stroke="#B4B2A9" strokeWidth={0.5}/>
      <text x={CX} y={cy} textAnchor="middle" dominantBaseline="central"
        fontSize={10.5} fill="#5f5e5a">{label}</text>
    </g>
  );

  const Term = ({cy, label, fill, stroke}) => (
    <g>
      <rect x={CX+74} y={cy-13} width={152} height={26} rx={5} fill={fill} stroke={stroke} strokeWidth={0.5}/>
      <text x={CX+150} y={cy} textAnchor="middle" dominantBaseline="central"
        fontSize={10} fill={stroke==="#888780"?"#5F5E5A":stroke}>{label}</text>
    </g>
  );

  const Arr = ({y1, y2}) => (
    <line x1={CX} y1={y1} x2={CX} y2={y2} stroke="#B4B2A9" strokeWidth={1} markerEnd={AR}/>
  );

  const Lbl = ({y, text}) => (
    <text x={14} y={y} fontSize={9} fill="#ccc" fontWeight={600} letterSpacing=".07em">{text}</text>
  );

  return (
    <svg viewBox="0 0 618 726" style={{width:"100%"}}>
      <defs>
        <marker id="dfa" viewBox="0 0 10 10" refX={8} refY={5} markerWidth={6} markerHeight={6} orient="auto-start-reverse">
          <path d="M2 1L8 5L2 9" fill="none" stroke="context-stroke" strokeWidth={1.5} strokeLinecap="round" strokeLinejoin="round"/>
        </marker>
      </defs>

      {/* ① Acquire */}
      <Lbl y={28} text="① ACQUIRE"/>
      <Box1 y={18} fill="#F1EFE8" stroke="#B4B2A9" title="Multiple scheduler instances"/>
      <Arr y1={52} y2={72}/>
      <Box2 y={76} fill="#E1F5EE" stroke="#5DCAA5"
        title="SELECT … FOR UPDATE SKIP LOCKED"
        sub="WHERE status IN ('REPAIR', 'REJECTED')"/>
      <Arr y1={128} y2={146}/>
      <Dia cy={162} label="Rows found?"/>
      <text x={CX+66} y={157} fontSize={9.5} fill="#ccc">NO</text>
      <line x1={CX+62} y1={162} x2={CX+74} y2={162} stroke="#B4B2A9" strokeWidth={1} markerEnd={AR}/>
      <Term cy={162} label="No rows — retry" fill="#F1EFE8" stroke="#888780"/>
      <text x={CX+4} y={193} fontSize={9.5} fill="#ccc">YES</text>
      <Arr y1={182} y2={202}/>

      {/* ② Claim */}
      <Lbl y={220} text="② CLAIM"/>
      <Box2 y={206} fill="#EEEDFE" stroke="#AFA9EC"
        title="UPDATE cases — atomic lock"
        sub="locked_by · lock_expires_at · version++"/>
      <Arr y1={258} y2={278}/>
      <Dia cy={294} label="0 rows updated?"/>
      <text x={CX+66} y={289} fontSize={9.5} fill="#ccc">YES</text>
      <line x1={CX+62} y1={294} x2={CX+74} y2={294} stroke="#B4B2A9" strokeWidth={1} markerEnd={AR}/>
      <Term cy={294} label="Version conflict — skip" fill="#FAECE7" stroke="#D85A30"/>
      <text x={CX+4} y={325} fontSize={9.5} fill="#ccc">NO</text>
      <Arr y1={314} y2={334}/>

      {/* ③ Guard */}
      <Lbl y={352} text="③ IDEMPOTENCY GUARD"/>
      <Box2 y={338} fill="#FAEEDA" stroke="#FAC775"
        title="INSERT case_replay_history"
        sub="idempotency_key = UUID (generated before the call)"/>
      <Arr y1={390} y2={410}/>
      <Dia cy={426} label="Duplicate key?"/>
      <text x={CX+66} y={421} fontSize={9.5} fill="#ccc">YES</text>
      <line x1={CX+62} y1={426} x2={CX+74} y2={426} stroke="#B4B2A9" strokeWidth={1} markerEnd={AR}/>
      <Term cy={426} label="Already logged — stop" fill="#FAEEDA" stroke="#BA7517"/>
      <text x={CX+4} y={457} fontSize={9.5} fill="#ccc">NO</text>
      <Arr y1={446} y2={466}/>

      {/* ④ Process */}
      <Lbl y={484} text="④ PROCESS &amp; RELEASE"/>
      <Box1 y={470} fill="#E6F1FB" stroke="#85B7EB" title="Execute replay logic"/>
      <Arr y1={504} y2={524}/>
      <Box2 y={528} fill="#E1F5EE" stroke="#5DCAA5"
        title="UPDATE cases — release lock"
        sub="final status · locked_by=NULL · version++"/>
      <Arr y1={580} y2={600}/>
      <Box2 y={604} fill="#FAEEDA" stroke="#FAC775"
        title="UPDATE replay_history"
        sub="outcome = SUCCESS / FAILURE · completed_at = now()"/>

      {/* Steps ②④ transaction note */}
      <text x={CX} y={668} textAnchor="middle" fontSize={10} fill="#bbb">
        Steps ②–④ execute atomically in a single database transaction
      </text>

      {/* Crash safety note */}
      <rect x={52} y={678} width={514} height={38} rx={6}
        fill="#F1EFE8" stroke="#D3D1C7" strokeWidth={0.5} strokeDasharray="4 3"/>
      <text x={CX} y={692} textAnchor="middle" dominantBaseline="central"
        fontSize={10} fill="#888" fontWeight={500}>Crash safety net</text>
      <text x={CX} y={706} textAnchor="middle" dominantBaseline="central"
        fontSize={10} fill="#5f5e5a">
        lock_expires_at &lt; now() → case re-eligible for any healthy instance
      </text>
    </svg>
  );
}

/* ── ER Diagram View ───────────────────────────────────── */
function ERView() {
  const HH = 34, RH = 19;
  const entities = [
    { id:"cases", x:208, y:200, w:218, pal:"teal", rows:[
      "[PK] case_id",
      "customer_id  (ext. ref)",
      "journey_name  VARCHAR(128)",
      "status  ENUM · IDX",
      "locked_by · lock_expires_at",
      "version  (OCC)",
    ]},
    { id:"repair_reason_codes", x:18, y:24, w:176, pal:"teal", rows:[
      "[PK] reason_id",
      "reason_code  UNIQUE",
      "description · is_active",
    ]},
    { id:"case_repair_reasons", x:446, y:24, w:178, pal:"blue", rows:[
      "[PK] id",
      "[FK] case_id",
      "[FK] reason_id",
      "repair_notes?  added_at",
    ]},
    { id:"case_status_history", x:18, y:448, w:188, pal:"amber", rows:[
      "[PK] history_id",
      "[FK] case_id",
      "old_status?  new_status",
      "changed_at  IDX",
    ]},
    { id:"case_replay_history", x:446, y:430, w:178, pal:"violet", rows:[
      "[PK] replay_id",
      "[FK] case_id",
      "attempt_number  UNIQUE*",
      "idempotency_key  UNIQUE",
      "outcome  ENUM",
      "triggered_at  IDX",
    ]},
  ];
  const getH = e => HH + e.rows.length * RH + 8;

  return (
    <svg viewBox="0 0 640 618" style={{width:"100%"}}>
      <defs>
        <marker id="era" viewBox="0 0 10 10" refX={8} refY={5} markerWidth={5} markerHeight={5} orient="auto-start-reverse">
          <path d="M2 1L8 5L2 9" fill="none" stroke="context-stroke" strokeWidth={1.5} strokeLinecap="round" strokeLinejoin="round"/>
        </marker>
      </defs>

      {/* ── Relationship lines (drawn first, behind boxes) ── */}

      {/* repair_reason_codes → case_repair_reasons (1:N, reason_id) */}
      <line x1={194} y1={43} x2={446} y2={43} stroke="#B4B2A9" strokeWidth={1} markerEnd="url(#era)"/>
      <text x={197} y={39} fontSize={9.5} fill="#888">1</text>
      <text x={430} y={39} fontSize={9.5} fill="#888">N</text>

      {/* cases → case_repair_reasons (1:N, case_id) */}
      <path d="M426,244 L440,244 L440,76 L446,76"
        fill="none" stroke="#B4B2A9" strokeWidth={1} markerEnd="url(#era)"/>
      <text x={428} y={241} fontSize={9.5} fill="#888">1</text>
      <text x={434} y={80} fontSize={9.5} fill="#888">N</text>

      {/* cases → case_status_history (1:N, case_id) */}
      <path d="M278,354 L278,432 L112,432 L112,448"
        fill="none" stroke="#B4B2A9" strokeWidth={1} markerEnd="url(#era)"/>
      <text x={272} y={352} fontSize={9.5} fill="#888">1</text>
      <text x={105} y={445} fontSize={9.5} fill="#888">N</text>

      {/* cases → case_replay_history (1:N, case_id) */}
      <path d="M426,324 L440,324 L440,504 L446,504"
        fill="none" stroke="#B4B2A9" strokeWidth={1} markerEnd="url(#era)"/>
      <text x={428} y={321} fontSize={9.5} fill="#888">1</text>
      <text x={434} y={508} fontSize={9.5} fill="#888">N</text>

      {/* ── Entity boxes ──────────────────────────────────── */}
      {entities.map(ent => {
        const p = P[ent.pal];
        const h = getH(ent);
        return (
          <g key={ent.id}>
            {/* Shadow */}
            <rect x={ent.x+2} y={ent.y+2} width={ent.w} height={h} rx={7}
              fill={p.m} opacity={0.1}/>
            {/* Body */}
            <rect x={ent.x} y={ent.y} width={ent.w} height={h} rx={7}
              fill="#fff" stroke={p.m} strokeWidth={0.75}/>
            {/* Header bg */}
            <rect x={ent.x} y={ent.y} width={ent.w} height={HH} rx={7} fill={p.f}/>
            <rect x={ent.x} y={ent.y+HH-7} width={ent.w} height={7} fill={p.f}/>
            {/* Top accent stripe */}
            <rect x={ent.x} y={ent.y} width={ent.w} height={3} rx={2} fill={p.s}/>
            {/* Table name */}
            <text x={ent.x+10} y={ent.y+HH/2+1}
              dominantBaseline="middle"
              fontSize={9.5} fontFamily="monospace" fontWeight={700} fill={p.t}>
              {ent.id}
            </text>
            {/* Header separator */}
            <line x1={ent.x} y1={ent.y+HH}
              x2={ent.x+ent.w} y2={ent.y+HH}
              stroke={p.m} strokeWidth={0.5}/>
            {/* Rows */}
            {ent.rows.map((row, i) => {
              const isPK = row.startsWith("[PK]");
              const isFK = row.startsWith("[FK]");
              return (
                <text key={i}
                  x={ent.x+10}
                  y={ent.y+HH+i*RH+RH/2+2}
                  dominantBaseline="middle"
                  fontSize={9.5} fontFamily="monospace"
                  fontWeight={isPK||isFK ? 600 : 400}
                  fill={isPK ? p.s : isFK ? "#BA7517" : "#374151"}>
                  {row}
                </text>
              );
            })}
          </g>
        );
      })}

      {/* ── Legend ───────────────────────────────────────── */}
      <line x1={18} y1={606} x2={48} y2={606}
        stroke="#B4B2A9" strokeWidth={1} markerEnd="url(#era)"/>
      <text x={54} y={610} fontSize={9.5} fill="#888">
        1 : N relationship  (arrowhead points to the "many" side)
      </text>
    </svg>
  );
}

/* ── App ───────────────────────────────────────────────── */
export default function App() {
  const [tab, setTab] = useState("schema");
  const TABS = [
    { id:"schema", label:"Schema" },
    { id:"flow",   label:"Data Flow" },
    { id:"er",     label:"ER Diagram" },
  ];

  return (
    <div style={{fontFamily:"system-ui,sans-serif",background:"#fff",minHeight:"100vh"}}>
      {/* Top bar */}
      <div style={{padding:"14px 16px 0",borderBottom:"1px solid #e5e7eb"}}>
        <div style={{fontSize:10,color:"#bbb",fontWeight:600,letterSpacing:".1em",marginBottom:10}}>
          CASE RECORD MANAGEMENT · POSTGRESQL
        </div>
        <div style={{display:"flex",gap:0}}>
          {TABS.map(t=>(
            <button key={t.id} onClick={()=>setTab(t.id)} style={{
              padding:"8px 20px",border:"none",background:"none",cursor:"pointer",
              fontSize:13,fontWeight:tab===t.id?500:400,
              color:tab===t.id?"#1D9E75":"#6b7280",
              borderBottom:tab===t.id?"2px solid #1D9E75":"2px solid transparent",
              transition:"all .15s",
            }}>{t.label}</button>
          ))}
        </div>
      </div>

      {/* Content */}
      <div style={{padding:"14px 16px"}}>
        {tab==="schema" && <SchemaView/>}
        {tab==="flow"   && <DataFlowView/>}
        {tab==="er"     && <ERView/>}
      </div>
    </div>
  );
}
