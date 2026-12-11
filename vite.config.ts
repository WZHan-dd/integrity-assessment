import {defineConfig} from 'vite'
import vue from '@vitejs/plugin-vue'
const ownOrigin='http://127.0.0.1:4173'
const api='/admin-api/integrity'
export default defineConfig(({command})=>{
  const token=command==='serve'?process.env.INTEGRITY_LOCAL_WRITER:undefined
  if(token&&!/^[a-f0-9]{64}$/.test(token))throw Error('Invalid local development credential')
  return {
    plugins:[vue(),{
      name:'local-questionnaire-proxy-boundary',
      configureServer(server){
        if(!token)return
        server.middlewares.use((req,res,next)=>{
          if(!req.url?.startsWith(api+'/'))return next()
          if(req.headers.host!=='127.0.0.1:4173'||
            (req.headers.origin!==undefined&&req.headers.origin!==ownOrigin)||
            (req.headers['sec-fetch-site']!==undefined&&req.headers['sec-fetch-site']!=='same-origin')){
            res.statusCode=403
            res.setHeader('Content-Type','application/json')
            res.end(JSON.stringify({code:403,msg:'本地代理仅接受同源请求',data:null}))
            return
          }
          next()
        })
      }
    }],
    server:{
      cors:false,
      proxy:{
        '/public-api/integrity':'http://127.0.0.1:4181',
        [api]:{
          target:'http://127.0.0.1:4181',
          configure(proxy){
            if(token)proxy.on('proxyReq',request=>request.setHeader('Authorization','Bearer '+token))
          }
        }
      }
    }
  }
})
